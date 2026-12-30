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
 * The end of a session stops its refresh token, but its session JWT stays valid until it expires: a request with a
 * session JWT reads the OpenCelium user, but not the session record.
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

	public IssuedTokens start(AuthenticatedUser user) {
		SessionRecord session = newSession(user, null);
		var principal = new UserPrincipal(user.userId(), user.tenantId(), session.id(), user.roles());
		return tokens.issue(principal, session.tokenId(), session.endsAt());
	}

	public String startForLoginCode(AuthenticatedUser user, String loginVerifierHash) {
		String codeId = randomId();
		SessionRecord session = newSession(user, codeId);
		return loginCodes.issue(user.userId(), user.tenantId(), session.id(), codeId, loginVerifierHash).getTokenValue();
	}

	public IssuedTokens exchange(Jwt loginCode, String loginVerifier) {
		// First: a person who has only the login code must not use it up or end the session.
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

	public IssuedTokens refresh(Jwt refreshToken) {
		String tokenId = refreshToken.getId();
		SessionRecord session = liveSession(refreshToken);
		if (!session.tokenId().equals(tokenId)) {
			// Another person can have a copy of the refresh token, so the session ends for both.
			throw endSession(session, "an old refresh token came again");
		}
		UserPrincipal principal = principalOf(session);
		String newTokenId = randomId();
		if (!sessions.replaceTokenId(session.id(), tokenId, newTokenId)) {
			throw endSession(session, "another refresh used the refresh token first");
		}
		return tokens.issue(principal, newTokenId, session.endsAt());
	}

	public void end(Jwt refreshToken) {
		sessions.delete(refreshToken.getClaimAsString(SessionTokens.SESSION_ID_CLAIM));
	}

	/**
	 * This method and {@link #endAllExcept} do not end the open TOTP logins of the user: {@code UserSessions} ends
	 * both.
	 */
	public void endAll(String userId) {
		sessions.deleteAllOfUser(userId);
	}

	public void endAllExcept(String userId, String keptSessionId) {
		sessions.deleteAllOfUserExcept(userId, keptSessionId);
	}

	private SessionRecord newSession(AuthenticatedUser user, String codeId) {
		Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
		var session = new SessionRecord(randomId(), user.tenantId().value(), user.userId(), randomId(), codeId, now,
				now.plus(SESSION_LIFETIME));
		sessions.insert(session);
		return session;
	}

	private SessionRecord liveSession(Jwt token) {
		SessionRecord session = sessions.findById(token.getClaimAsString(SessionTokens.SESSION_ID_CLAIM))
				.orElseThrow(() -> new SessionEndedException("the session does not exist"));
		// The TTL index removes a record only some time after its end.
		if (!clock.instant().isBefore(session.endsAt())) {
			throw new SessionEndedException("the session reached its end");
		}
		return session;
	}

	private UserPrincipal principalOf(SessionRecord session) {
		UserAccount user = users.findById(session.userId()).filter(found -> !found.locked())
				.orElseThrow(() -> endSession(session, "the OpenCelium user is locked or deleted"));
		return new UserPrincipal(session.userId(), TenantId.of(session.tenantId()), session.id(), user.roles());
	}

	private SessionEndedException endSession(SessionRecord session, String reason) {
		sessions.delete(session.id());
		return new SessionEndedException(
				reason + " (session " + session.id() + ", OpenCelium user " + session.userId() + ")");
	}

	private static String randomId() {
		return UUID.randomUUID().toString();
	}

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
