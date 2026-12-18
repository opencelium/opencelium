package io.opencelium.core.auth.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.user.UserAccount;
import io.opencelium.core.user.UserService;

/**
 * Starts, refreshes and ends the sessions of the OpenCelium users of the current tenant. A session record holds the
 * state of each session: its user, its end, and the token ID of its current refresh token.
 * <ul>
 * <li>A login starts a new session with a new random ID. It ends 24 hours after its start. Each login starts a new
 * session, also for a user with a session already.</li>
 * <li>A redirect login starts its session before the browser returns to the frontend, and gives the login code of the
 * session. The session record holds the code ID of the login code until the HTTP client exchanges the login code for
 * the 2 tokens. The exchange needs the login verifier whose hash the login code holds, and it uses the login code
 * once: a second use ends the session, also when 2 exchanges come at the same time. An exchange for a locked or
 * deleted user ends the session too.</li>
 * <li>A refresh gives 2 new tokens, and the old refresh token stops. The new session JWT carries the roles that the
 * user has now. The refresh ends the session instead when the refresh token is an old one, or when the user is locked
 * or deleted: a second use of a refresh token can mean that another person has a copy of it. A refresh never moves
 * the end of the session.</li>
 * <li>A logout ends the session. Its session JWT stays valid until it expires, because a session JWT is valid without
 * a read of the database.</li>
 * <li>The end of the sessions of 1 OpenCelium user, for example after a lock or a new password, deletes each session
 * record of the user. The session JWT of such a session stays valid until it expires, as after a logout.</li>
 * </ul>
 * The service gets each refresh token from the decoder of its type, so the signature, the type and the expiry are
 * correct already.
 */
@Service
public final class SessionService {

	static final Duration SESSION_LIFETIME = Duration.ofHours(24);

	private final SessionTokens tokens;

	private final LoginCodes loginCodes;

	private final SessionRepository sessions;

	private final UserService users;

	private final Clock clock;

	SessionService(SessionTokens tokens, LoginCodes loginCodes, SessionRepository sessions, UserService users,
			Clock clock) {
		this.tokens = tokens;
		this.loginCodes = loginCodes;
		this.sessions = sessions;
		this.users = users;
		this.clock = clock;
	}

	/**
	 * @param user the OpenCelium user of the login, of the current tenant
	 * @return the session JWT and the refresh token of the new session
	 */
	public IssuedTokens start(AuthenticatedUser user) {
		SessionRecord session = newSession(user, null);
		var principal = new UserPrincipal(user.userId(), user.tenantId(), session.id(), user.roles());
		return tokens.issue(principal, session.tokenId(), session.endsAt());
	}

	/**
	 * Starts the session of a redirect login for the OpenCelium user and issues its login code. The session has no
	 * token yet: the exchange of the login code gives them. Until then no refresh token has the token ID of the record.
	 *
	 * @param user              the OpenCelium user of the login, of the current tenant
	 * @param loginVerifierHash the hash of the login verifier of the HTTP client that started the login
	 * @return the login code
	 */
	public String startForLoginCode(AuthenticatedUser user, String loginVerifierHash) {
		String codeId = randomId();
		SessionRecord session = newSession(user, codeId);
		return loginCodes.issue(user.userId(), user.tenantId(), session.id(), codeId, loginVerifierHash).getTokenValue();
	}

	/**
	 * Gives the 2 tokens of the session of a valid login code, once. The login verifier must be the one whose hash the
	 * login code holds; an exchange with a wrong one uses nothing and ends nothing. The refresh token has the token ID
	 * that the session record held already, and that no token held before. The session JWT has the roles that the
	 * OpenCelium user has now.
	 *
	 * @param loginCode     a login code that the decoder of its type accepted
	 * @param loginVerifier the login verifier that the HTTP client gives with the login code
	 * @throws InvalidLoginVerifierException when the hash of the login verifier is not the hash of the login code
	 * @throws SessionEndedException         when the session does not exist or reached its end, when the login code
	 *                                       was used already, or when the OpenCelium user is locked or deleted
	 */
	public IssuedTokens exchange(Jwt loginCode, String loginVerifier) {
		if (!hashMatches(loginVerifier, loginCode.getClaimAsString(LoginCodes.LOGIN_VERIFIER_HASH_CLAIM))) {
			throw new InvalidLoginVerifierException();
		}
		String codeId = loginCode.getId();
		SessionRecord session = liveSession(loginCode);
		if (!codeId.equals(session.codeId())) {
			throw endSession(session, "a login code came a second time");
		}
		UserPrincipal principal = principalOf(session);
		if (!sessions.useLoginCode(session.id(), codeId)) {
			throw endSession(session, "another exchange used the login code first");
		}
		return tokens.issue(principal, session.tokenId(), session.endsAt());
	}

	/**
	 * Gives 2 new tokens for the session of a valid refresh token, and the old refresh token stops.
	 *
	 * @param refreshToken a refresh token that the decoder of its type accepted
	 * @throws SessionEndedException when the session does not exist or reached its end, when the refresh token is an
	 *                               old one, or when the OpenCelium user is locked or deleted
	 */
	public IssuedTokens refresh(Jwt refreshToken) {
		String tokenId = refreshToken.getId();
		SessionRecord session = liveSession(refreshToken);
		if (!session.tokenId().equals(tokenId)) {
			throw endSession(session, "an old refresh token came again");
		}
		UserPrincipal principal = principalOf(session);
		String newTokenId = randomId();
		if (!sessions.replaceTokenId(session.id(), tokenId, newTokenId)) {
			throw endSession(session, "another refresh used the refresh token first");
		}
		return tokens.issue(principal, newTokenId, session.endsAt());
	}

	/**
	 * Ends the session of a valid refresh token. Its session JWT stays valid until it expires. A session that ended
	 * already is no error.
	 *
	 * @param refreshToken a refresh token that the decoder of its type accepted
	 */
	public void end(Jwt refreshToken) {
		sessions.delete(refreshToken.getClaimAsString(SessionTokens.SESSION_ID_CLAIM));
	}

	/**
	 * Deletes each session record of the user in the current tenant, so that no refresh token of such a session gives
	 * new tokens, also after the user is unlocked. A session record of another tenant stays, also with the same user ID.
	 * This method does not end the TOTP challenges of the user: the end of the sessions that the user feature asks for
	 * calls it together with the end of those.
	 */
	public void endAll(String userId) {
		sessions.deleteAllOfUser(userId);
	}

	/**
	 * Deletes each session record of the user in the current tenant except the record of the kept session, so that the
	 * kept session still refreshes and no other session of the user does. A record of another tenant stays. This method
	 * does not end the TOTP challenges of the user, as {@link #endAll} does not.
	 */
	public void endAllExcept(String userId, String keptSessionId) {
		sessions.deleteAllOfUserExcept(userId, keptSessionId);
	}

	/**
	 * Inserts the record of a new session of the user, with a random ID and token ID, that ends
	 * {@link #SESSION_LIFETIME} after now.
	 *
	 * @param codeId the code ID of the login code of the session, or {@code null} for a session without one
	 */
	private SessionRecord newSession(AuthenticatedUser user, String codeId) {
		Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
		var session = new SessionRecord(randomId(), user.tenantId().value(), user.userId(), randomId(), codeId, now,
				now.plus(SESSION_LIFETIME));
		sessions.insert(session);
		return session;
	}

	/**
	 * The record of the session of the token. MongoDB removes a record after its end only approximately each 60
	 * seconds, so the end is checked here too.
	 *
	 * @throws SessionEndedException when the record does not exist or the session reached its end
	 */
	private SessionRecord liveSession(Jwt token) {
		SessionRecord session = sessions.findById(token.getClaimAsString(SessionTokens.SESSION_ID_CLAIM))
				.orElseThrow(() -> new SessionEndedException("the session does not exist"));
		if (!clock.instant().isBefore(session.endsAt())) {
			throw new SessionEndedException("the session reached its end");
		}
		return session;
	}

	/**
	 * The principal of the session with the roles that its OpenCelium user has now.
	 *
	 * @throws SessionEndedException after it ended the session, when the user is locked or deleted
	 */
	private UserPrincipal principalOf(SessionRecord session) {
		UserAccount user = users.findById(session.userId()).filter(found -> !found.locked())
				.orElseThrow(() -> endSession(session, "the OpenCelium user is locked or deleted"));
		return new UserPrincipal(session.userId(), TenantId.of(session.tenantId()), session.id(), user.roles());
	}

	/**
	 * Deletes the session record. The reason names the session and its user: they are not secrets, and an operator
	 * needs them to find the user of a refresh token that another person can have a copy of.
	 */
	private SessionEndedException endSession(SessionRecord session, String reason) {
		sessions.delete(session.id());
		return new SessionEndedException(
				reason + " (session " + session.id() + ", OpenCelium user " + session.userId() + ")");
	}

	private static String randomId() {
		return UUID.randomUUID().toString();
	}

	/**
	 * Whether the SHA-256 hash of the ASCII bytes of the login verifier, in the base64url form without padding, is the
	 * hash that the login code holds. The comparison does not stop at the first byte that differs. A login verifier is a
	 * random value and no key material, and its hash uses no key. The controller accepts only ASCII login verifiers, so
	 * the encoding loses no character.
	 */
	private static boolean hashMatches(String loginVerifier, String expectedHash) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest(loginVerifier.getBytes(StandardCharsets.US_ASCII));
			String hashText = Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
			return MessageDigest.isEqual(hashText.getBytes(StandardCharsets.US_ASCII),
					expectedHash.getBytes(StandardCharsets.US_ASCII));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("Each JVM has SHA-256.", ex);
		}
	}

}
