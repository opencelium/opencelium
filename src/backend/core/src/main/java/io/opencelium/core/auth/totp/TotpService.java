package io.opencelium.core.auth.totp;

import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.OptionalLong;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.auth.session.AuthenticatedUser;
import io.opencelium.core.auth.session.SessionService;
import io.opencelium.core.auth.totp.TotpConfirmResult.ConfirmRefusal;
import io.opencelium.core.auth.totp.TotpDisableResult.DisableRefusal;
import io.opencelium.core.auth.totp.TotpLoginResult.LoginRefusal;
import io.opencelium.core.auth.totp.TotpSetupResult.SetupRefusal;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.secrets.NewTotpSecret;
import io.opencelium.core.secrets.TotpCodes;
import io.opencelium.core.secrets.TotpSecrets;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.user.TotpBlock;
import io.opencelium.core.user.UserDocument;
import io.opencelium.core.user.UserService;
import io.opencelium.core.user.UserTotpService;

/**
 * The TOTP second factor of a local OpenCelium user: the start and the confirmation of its setup, the end of a login
 * with a code, and the end of TOTP. A code is a TOTP code of the authenticator app or a recovery code. A code of 10
 * digits is a recovery code; each other code is a TOTP code, and a TOTP code that is not 6 digits is a wrong one.
 * <p>
 * Each operation gives a result, and a refusal is a result too: it names its cause and carries a reason for the log. A
 * reason holds the ID of the user when core knows it, and never a TOTP secret, a TOTP challenge, a code, a recovery
 * code, a password or a token. The steps of each operation run in the order that its comment gives, and the order is a
 * part of the rule: a later step must not run before an earlier one refused or passed.
 * <p>
 * Core keeps a TOTP secret and each recovery code as a secret of the tenant, and the user document holds only their
 * secret references. A secret that no user document holds any more is deleted after the update of the user. An
 * operation does not fail when that delete fails: the log names the reference of the left-over ciphertext, which holds
 * no plaintext.
 */
@Service
final class TotpService {

	/**
	 * How often the start of a setup is tried again when another request changed the TOTP data of the user after the
	 * read, for example a second setup of the same user at the same time. Each try reads the user again.
	 */
	private static final int SETUP_ATTEMPTS = 3;

	/**
	 * How often the confirmation is tried again when another request changed the TOTP data of the user after the read,
	 * for example a second confirmation of the same user at the same time. Each try reads the user again.
	 */
	private static final int CONFIRM_ATTEMPTS = 3;

	private static final Log log = LogFactory.getLog(TotpService.class);

	private final DeploymentMode mode;

	private final TotpChallenges challenges;

	private final UserService users;

	private final UserTotpService userTotp;

	private final TotpSecrets totpSecrets;

	private final TotpCodes totpCodes;

	private final RecoveryCodes recoveryCodes;

	private final RecoveryCodeLookup recoveryCodeLookup;

	private final SecretProvider secrets;

	private final SettingReader settings;

	private final SessionService sessions;

	private final PasswordEncoder passwordEncoder;

	private final Clock clock;

	TotpService(OpenCeliumProperties properties, TotpChallenges challenges, UserService users,
			UserTotpService userTotp, TotpSecrets totpSecrets, TotpCodes totpCodes, RecoveryCodes recoveryCodes,
			RecoveryCodeLookup recoveryCodeLookup, SecretProvider secrets, SettingReader settings,
			SessionService sessions, PasswordEncoder passwordEncoder, Clock clock) {
		this.mode = properties.deploymentMode();
		this.challenges = challenges;
		this.users = users;
		this.userTotp = userTotp;
		this.totpSecrets = totpSecrets;
		this.totpCodes = totpCodes;
		this.recoveryCodes = recoveryCodes;
		this.recoveryCodeLookup = recoveryCodeLookup;
		this.secrets = secrets;
		this.settings = settings;
		this.sessions = sessions;
		this.passwordEncoder = passwordEncoder;
		this.clock = clock;
	}

	/**
	 * The end of a login with TOTP on: the TOTP challenge that the login with the password gave, and a code. A correct
	 * code that core did not accept before starts a session. The steps run in this order, and each refusal starts no
	 * session:
	 * <ol>
	 * <li>The cloud mode refuses each call with {@link LoginRefusal#TOTP_NOT_AVAILABLE}, before it reads a tenant
	 * document.</li>
	 * <li>A TOTP challenge that core does not know, that reached its end, or whose user does not exist or has TOTP off
	 * any more gets {@link LoginRefusal#CHALLENGE_ENDED}, also when a request that turns off TOTP deletes the TOTP
	 * secret before the comparison of a TOTP code. The person logs in again with the password; no other refusal fits
	 * these cases. A user that turned TOTP off after the password must not get a session with a TOTP challenge and no
	 * code.</li>
	 * <li>Core takes an attempt in the TOTP block of the user, before it compares the code. The attempt counts as a
	 * wrong code until a correct code sets the count to 0. A request gets no attempt during a block, and when the count
	 * is at the limit of the setting {@value TotpConfig#MAX_WRONG_CODES}, which starts a block. It gets
	 * {@link LoginRefusal#BLOCKED}, for each code, also a correct one, and core compares no code and uses no recovery
	 * code. Thus the limit caps the codes that core compares, also when many requests with 1 TOTP challenge run at the
	 * same time.</li>
	 * <li>A wrong code gets {@link LoginRefusal#WRONG_CODE}, and the TOTP challenge stays valid, so the person tries
	 * again. The wrong code of the attempt that reached the limit starts the block and gets
	 * {@link LoginRefusal#BLOCKED} instead. A code is wrong when it is none of these:
	 * <ul>
	 * <li>A TOTP code that is correct for the TOTP secret of the user, and that core did not accept before. A TOTP code
	 * of a time step that is not later than the last accepted one is a TOTP code that core accepted before. The update
	 * that stores the time step also needs the TOTP secret that the code was compared with, so a TOTP code of an old
	 * TOTP secret cannot pass after the user got a new one. The same update sets the count of the TOTP block to 0.</li>
	 * <li>A recovery code that the user has not used. Core reads each unused recovery code at the moment of the
	 * comparison, and it compares them all in constant time. A recovery code that a login used, and a recovery code of
	 * another user, are wrong codes. A correct recovery code sets the count of the TOTP block to 0 at once, so that a
	 * refusal for another reason, a locked user or a TOTP challenge that another request used, does not leave its
	 * attempt counted as a wrong code.</li>
	 * </ul>
	 * A correct code whose update then refuses it, for example because another request used it first, is a wrong code
	 * with the attempt that the request holds.</li>
	 * <li>A locked user gets {@link LoginRefusal#USER_LOCKED}, only after a correct code, so that a wrong code does not
	 * learn that the user is locked. A recovery code that core refuses here stays usable.</li>
	 * <li>The TOTP challenge is used in 1 operation of the database. Of 2 requests with 2 correct codes for 1 TOTP
	 * challenge, only 1 uses it and starts a session; the other gets {@link LoginRefusal#CHALLENGE_ENDED}, and its
	 * recovery code stays usable.</li>
	 * <li>A correct recovery code is used in 1 conditional update of the user, and then core deletes its secret. Of 2
	 * requests with the same recovery code, only 1 uses it; the other gets the result of a wrong code.</li>
	 * </ol>
	 *
	 * @param totpChallenge the TOTP challenge that the login with the password gave
	 * @param code          a TOTP code or a recovery code
	 * @throws IllegalStateException when the requests that run at the same time change the TOTP block of the user on
	 *                               each try for an attempt
	 */
	TotpLoginResult login(String totpChallenge, String code) {
		if (mode == DeploymentMode.CLOUD) {
			return new TotpLoginResult.Refused(LoginRefusal.TOTP_NOT_AVAILABLE, "the deployment mode is cloud");
		}
		Optional<TotpChallengeRecord> challenge = challenges.find(totpChallenge);
		if (challenge.isEmpty()) {
			return new TotpLoginResult.Refused(LoginRefusal.CHALLENGE_ENDED,
					"the TOTP challenge is unknown or reached its end");
		}
		Optional<UserDocument> found = users.findById(challenge.get().userId()).filter(UserDocument::isTotpOn);
		if (found.isEmpty()) {
			return new TotpLoginResult.Refused(LoginRefusal.CHALLENGE_ENDED, "the OpenCelium user "
					+ challenge.get().userId() + " of the TOTP challenge does not exist or has TOTP off");
		}
		UserDocument user = found.get();
		int limit = settings.integer(TotpConfig.MAX_WRONG_CODES);
		Optional<TotpBlock> attempt;
		try {
			attempt = userTotp.takeTotpAttempt(user.id(), limit);
		}
		catch (NoSuchElementException ex) {
			return new TotpLoginResult.Refused(LoginRefusal.CHALLENGE_ENDED,
					"the OpenCelium user " + user.id() + " does not exist or turned TOTP off");
		}
		if (attempt.isEmpty()) {
			return new TotpLoginResult.Refused(LoginRefusal.BLOCKED,
					"the TOTP block of the OpenCelium user " + user.id() + " refuses the code");
		}
		var login = new CodeLogin(challenge.get(), user, code, attempt.get(), limit);
		return RecoveryCodes.hasTheForm(code) ? loginWithRecoveryCode(login) : loginWithTotpCode(login);
	}

	private TotpLoginResult loginWithTotpCode(CodeLogin login) {
		UserDocument user = login.user();
		OptionalLong timeStep;
		try {
			timeStep = totpCodes.acceptedTimeStep(user.totp().secret(), login.code(), clock.instant());
		}
		catch (IllegalStateException ex) {
			// The secret storage stops with this type for a secret that does not exist: a request that turns off TOTP
			// deleted the TOTP secret after the read of the user, so the TOTP challenge ended. The attempt of the
			// request does not end as a wrong code, because the TOTP block went with the TOTP data. Another cause of
			// the error stays an error.
			if (userTotp.holdsTotpSecret(user.id(), user.totp().secret())) {
				throw ex;
			}
			return new TotpLoginResult.Refused(LoginRefusal.CHALLENGE_ENDED,
					"the TOTP secret of the OpenCelium user " + user.id() + " was deleted or replaced after the read");
		}
		if (timeStep.isEmpty()) {
			return wrongLoginCode(login, "the TOTP code of the OpenCelium user " + user.id() + " is not correct");
		}
		if (!userTotp.useTotpTimeStep(user.id(), user.totp().secret(), timeStep.getAsLong())) {
			return wrongLoginCode(login, "the TOTP code of the OpenCelium user " + user.id()
					+ " was accepted before, the TOTP secret changed, or the TOTP block started");
		}
		Optional<TotpLoginResult.Refused> refusal = refusalAfterACorrectCode(login);
		if (refusal.isPresent()) {
			return refusal.get();
		}
		return startSession(user);
	}

	/**
	 * The recovery code stays usable until the login starts the session: a refusal for another reason than the code, a
	 * locked user or a TOTP challenge that another request used first, leaves the secret reference in the user
	 * document, so the checks come before the use. The count of the TOTP block is 0 from the comparison on, as for a
	 * correct TOTP code.
	 */
	private TotpLoginResult loginWithRecoveryCode(CodeLogin login) {
		UserDocument user = login.user();
		Optional<SecretReference> recoveryCode = recoveryCodeLookup.unusedRecoveryCode(user, login.code());
		if (recoveryCode.isEmpty()) {
			return wrongLoginCode(login,
					"the recovery code of the OpenCelium user " + user.id() + " is not correct or was used");
		}
		if (!userTotp.resetWrongTotpCodes(user.id())) {
			return wrongLoginCode(login, "the TOTP block of the OpenCelium user " + user.id()
					+ " started after the recovery code was compared");
		}
		Optional<TotpLoginResult.Refused> refusal = refusalAfterACorrectCode(login);
		if (refusal.isPresent()) {
			return refusal.get();
		}
		if (!userTotp.useRecoveryCode(user.id(), recoveryCode.get())) {
			return wrongLoginCode(login, "another request used the recovery code of the OpenCelium user " + user.id()
					+ " first, or the TOTP block started");
		}
		deleteQuietly(recoveryCode.get(), "The recovery code secret " + recoveryCode.get());
		return startSession(user);
	}

	/**
	 * The refusal for a wrong code of a login: the attempt of the request already counts, so the wrong code gets the
	 * result of the block only when its attempt reached the limit, and then it also starts the block.
	 */
	private TotpLoginResult.Refused wrongLoginCode(CodeLogin login, String reason) {
		boolean blocked = userTotp.endTotpAttemptWithWrongCode(login.user().id(), login.attempt(), login.limit());
		return blocked ? new TotpLoginResult.Refused(LoginRefusal.BLOCKED, reason + "; the TOTP block started")
				: new TotpLoginResult.Refused(LoginRefusal.WRONG_CODE, reason);
	}

	/**
	 * The 2 checks of a login whose code was correct, in this order: the lock of the user, then the use of the TOTP
	 * challenge, which deletes its challenge record.
	 *
	 * @return the refusal; nothing when the user is not locked and this request used the TOTP challenge
	 */
	private Optional<TotpLoginResult.Refused> refusalAfterACorrectCode(CodeLogin login) {
		UserDocument user = login.user();
		if (user.locked()) {
			return Optional.of(new TotpLoginResult.Refused(LoginRefusal.USER_LOCKED,
					"the OpenCelium user " + user.id() + " is locked"));
		}
		if (!challenges.use(login.challenge())) {
			return Optional.of(new TotpLoginResult.Refused(LoginRefusal.CHALLENGE_ENDED,
					"another request used the TOTP challenge of the OpenCelium user " + user.id() + " first"));
		}
		return Optional.empty();
	}

	private TotpLoginResult startSession(UserDocument user) {
		var authenticated = new AuthenticatedUser(user.id(), TenantId.of(user.tenantId()), user.roles());
		return new TotpLoginResult.SessionStarted(sessions.start(authenticated));
	}

	/**
	 * The start of the TOTP setup of the user of a session: the user gets a new TOTP secret in an unconfirmed setup. A
	 * second setup replaces the unconfirmed TOTP secret, and core deletes the replaced secret. The setup is for a local
	 * OpenCelium user only. The steps run in this order, and each refusal keeps the TOTP data of the user:
	 * <ol>
	 * <li>The cloud mode refuses each call with {@link SetupRefusal#TOTP_NOT_AVAILABLE}, before it reads a user.</li>
	 * <li>A user that does not exist any more gets {@link SetupRefusal#USER_DELETED}.</li>
	 * <li>A user with an OIDC link, and a user without a password in core, get
	 * {@link SetupRefusal#TOTP_NOT_AVAILABLE}.</li>
	 * <li>A user with TOTP on gets {@link SetupRefusal#TOTP_ON}.</li>
	 * </ol>
	 *
	 * @param principal the user of the session
	 * @throws IllegalStateException when each try finds other TOTP data of the user than the one before it
	 */
	TotpSetupResult startSetup(UserPrincipal principal) {
		if (mode == DeploymentMode.CLOUD) {
			return new TotpSetupResult.Refused(SetupRefusal.TOTP_NOT_AVAILABLE, "the deployment mode is cloud");
		}
		for (int attempt = 0; attempt < SETUP_ATTEMPTS; attempt++) {
			Optional<UserDocument> found = users.findById(principal.userId());
			if (found.isEmpty()) {
				return new TotpSetupResult.Refused(SetupRefusal.USER_DELETED, "the OpenCelium user "
						+ principal.userId() + " of the session " + principal.sessionId() + " does not exist");
			}
			UserDocument user = found.get();
			if (!user.isLocal()) {
				return new TotpSetupResult.Refused(SetupRefusal.TOTP_NOT_AVAILABLE,
						"the OpenCelium user " + user.id() + " has an OIDC link or no password in core");
			}
			if (user.isTotpOn()) {
				return new TotpSetupResult.Refused(SetupRefusal.TOTP_ON,
						"the OpenCelium user " + user.id() + " has TOTP on");
			}
			Optional<NewTotpSecret> started = replaceSetupSecret(principal, user);
			if (started.isPresent()) {
				return new TotpSetupResult.Started(started.get());
			}
		}
		throw new IllegalStateException("The TOTP setup of the OpenCelium user " + principal.userId()
				+ " did not start after " + SETUP_ATTEMPTS + " attempts: the user changed on each attempt.");
	}

	/**
	 * Makes a new TOTP secret and puts its reference into the user document in place of the unconfirmed one. The
	 * new secret stays only when the update changed the user, and the replaced secret is deleted after that update.
	 *
	 * @return the new TOTP secret, or nothing when the user changed since the read
	 */
	private Optional<NewTotpSecret> replaceSetupSecret(UserPrincipal principal, UserDocument user) {
		SecretReference replaced = user.totp() == null ? null : user.totp().secret();
		NewTotpSecret created = totpSecrets.create(principal.tenantId(), user.username());
		boolean started = false;
		try {
			started = userTotp.startTotpSetup(user.id(), replaced, created.reference());
		}
		finally {
			if (!started) {
				deleteQuietly(created.reference(), "The TOTP secret " + created.reference());
			}
		}
		if (!started) {
			return Optional.empty();
		}
		if (replaced != null) {
			deleteQuietly(replaced, "The TOTP secret " + replaced);
		}
		return Optional.of(created);
	}

	/**
	 * The confirmation of the TOTP setup of the user of a session with a TOTP code: a TOTP code of the TOTP secret of
	 * the setup turns on TOTP, and the result holds 10 new recovery codes. Core keeps each recovery code as a secret of
	 * the tenant, and the user document names these secrets and holds no recovery code.
	 * <p>
	 * The time step of the accepted TOTP code goes into the user document in the same update that turns on TOTP, so
	 * that the same TOTP code is not accepted again at a login. The update turns on TOTP only while the user document
	 * still holds the unconfirmed setup with the TOTP secret that the code was compared with, so of 2 confirmations at
	 * the same time only 1 turns on TOTP, and the other gets its answer from the new state of the user. A second setup
	 * of the same user at the same time can replace the TOTP secret, and delete it, between the read of the user and
	 * the comparison; the confirmation then reads the user again and compares the code with the new TOTP secret. A
	 * refused confirmation changes nothing; the setup stays and a new try is possible:
	 * <ul>
	 * <li>A user that does not exist any more gets {@link ConfirmRefusal#USER_DELETED}.</li>
	 * <li>A user without an unconfirmed setup, also a user with TOTP on, gets {@link ConfirmRefusal#NO_SETUP}.</li>
	 * <li>A TOTP code that is wrong for the TOTP secret of the setup, also a code of another form than 6 digits, gets
	 * {@link ConfirmRefusal#WRONG_CODE}.</li>
	 * </ul>
	 *
	 * @param principal the user of the session
	 * @param code      the TOTP code of the authenticator app
	 * @throws IllegalStateException when each try finds other TOTP data of the user than the one before it
	 */
	TotpConfirmResult confirmSetup(UserPrincipal principal, String code) {
		for (int attempt = 0; attempt < CONFIRM_ATTEMPTS; attempt++) {
			Optional<UserDocument> found = users.findById(principal.userId());
			if (found.isEmpty()) {
				return new TotpConfirmResult.Refused(ConfirmRefusal.USER_DELETED, "the OpenCelium user "
						+ principal.userId() + " of the session " + principal.sessionId() + " does not exist");
			}
			UserDocument user = found.get();
			UserDocument.Totp totp = user.totp();
			if (totp == null || totp.state() != UserDocument.TotpState.SETUP) {
				return new TotpConfirmResult.Refused(ConfirmRefusal.NO_SETUP,
						"the OpenCelium user " + user.id() + " has no unconfirmed TOTP setup");
			}
			OptionalLong timeStep;
			try {
				timeStep = totpCodes.acceptedTimeStep(totp.secret(), code, clock.instant());
			}
			catch (IllegalStateException ex) {
				// The secret storage stops with this type for a secret that does not exist: a second setup replaced
				// the TOTP secret after the read and deleted it. Another cause stays an error.
				if (setupChanged(user.id(), totp.secret())) {
					continue;
				}
				throw ex;
			}
			if (timeStep.isEmpty()) {
				return new TotpConfirmResult.Refused(ConfirmRefusal.WRONG_CODE,
						"the TOTP code of the OpenCelium user " + user.id() + " is not correct");
			}
			List<String> codes = recoveryCodes.generate();
			if (turnOn(principal.tenantId(), user.id(), totp.secret(), codes, timeStep.getAsLong())) {
				return new TotpConfirmResult.TurnedOn(codes);
			}
		}
		throw new IllegalStateException("The TOTP confirmation of the OpenCelium user " + principal.userId()
				+ " did not finish after " + CONFIRM_ATTEMPTS + " attempts: the user changed on each attempt.");
	}

	/**
	 * Keeps each recovery code as a secret of the tenant, and turns on TOTP with their secret references. The secrets
	 * are deleted when the update did not change the user, and when a secret failed to store.
	 * <p>
	 * An update that stops with an error can have changed the user before the error, so its secrets stay: a delete
	 * would leave a user with references to secrets that do not exist. A secret without a reference holds no plaintext
	 * and gives access to nothing.
	 *
	 * @param codes the new recovery codes
	 * @return whether TOTP is on now; false when the user changed since the read
	 */
	private boolean turnOn(TenantId tenant, String userId, SecretReference setupSecret, List<String> codes,
			long timeStep) {
		List<SecretReference> references = new ArrayList<>(codes.size());
		boolean stored = false;
		try {
			for (String code : codes) {
				references.add(store(tenant, code));
			}
			stored = true;
		}
		finally {
			if (!stored) {
				deleteRecoveryCodesQuietly(references);
			}
		}
		if (userTotp.turnOnTotp(userId, setupSecret, references, timeStep)) {
			return true;
		}
		deleteRecoveryCodesQuietly(references);
		return false;
	}

	/**
	 * Whether the user no longer holds the unconfirmed setup with this TOTP secret: it holds another setup, TOTP is on,
	 * or the user does not exist. The next try of the confirmation reads the user again and answers for that state.
	 */
	private boolean setupChanged(String userId, SecretReference setupSecret) {
		return users.findById(userId)
			.map(user -> user.totp() == null || user.totp().state() != UserDocument.TotpState.SETUP
					|| !setupSecret.equals(user.totp().secret()))
			.orElse(true);
	}

	/** Keeps the digits of the recovery code as the plaintext of a secret of the tenant, and zeroes the bytes. */
	private SecretReference store(TenantId tenant, String code) {
		byte[] plaintext = code.getBytes(StandardCharsets.US_ASCII);
		try {
			return secrets.store(tenant, plaintext);
		}
		finally {
			Arrays.fill(plaintext, (byte) 0);
		}
	}

	private void deleteRecoveryCodesQuietly(List<SecretReference> references) {
		for (SecretReference reference : references) {
			deleteQuietly(reference, "The recovery code secret " + reference);
		}
	}

	/**
	 * The end of TOTP of the user of a session: the user gives its password and a code, and core deletes the TOTP data
	 * of the user, which are the TOTP secret and each unused recovery code. The steps run in this order, and each
	 * refusal keeps TOTP on:
	 * <ol>
	 * <li>A user that does not exist any more gets {@link DisableRefusal#USER_DELETED}. A user without TOTP on, also a
	 * user with an unconfirmed setup, gets {@link DisableRefusal#TOTP_OFF}.</li>
	 * <li>A password that is not the password of the user gets {@link DisableRefusal#WRONG_PASSWORD}, before core takes
	 * an attempt: a request without the password does not use the code and does not count for the TOTP block, so a
	 * person who has only a session JWT cannot block the user.</li>
	 * <li>Core takes an attempt in the TOTP block of the user, before it compares the code, as the end of a login does.
	 * A request gets no attempt during a block, and when the count is at the limit of the setting
	 * {@value TotpConfig#MAX_WRONG_CODES}, which starts a block. It gets {@link DisableRefusal#BLOCKED}, for each code,
	 * also a correct one, and core compares no code and uses no recovery code. The wrong codes of the logins with TOTP
	 * on and of the ends of TOTP count together.</li>
	 * <li>A wrong code gets {@link DisableRefusal#WRONG_CODE}. The wrong code of the attempt that reached the limit
	 * starts the block and gets {@link DisableRefusal#BLOCKED} instead. A code is wrong when it is none of these:
	 * <ul>
	 * <li>A TOTP code that is correct for the TOTP secret of the user, and that core did not accept before. A TOTP code
	 * of a time step that is not later than the last accepted one is a TOTP code that core accepted before.</li>
	 * <li>A recovery code that the user has not used. A recovery code of another user is a wrong code.</li>
	 * </ul>
	 * A correct code whose update then refuses it, for example because another request turned TOTP off first, is a
	 * wrong code with the attempt that the request holds.</li>
	 * <li>A correct code deletes the TOTP data in 1 conditional update of the user, which also needs the same TOTP
	 * secret as the comparison, no TOTP block, and a time step that core did not accept before or a recovery code that
	 * is still unused. Then core deletes the secrets of the TOTP data that it read. The user document holds no TOTP
	 * block any more, so a new TOTP setup starts with a count of 0.</li>
	 * </ol>
	 *
	 * @param principal the user of the session
	 * @param password  the password of the user
	 * @param code      a TOTP code or a recovery code
	 * @throws IllegalStateException when the requests that run at the same time change the TOTP block of the user on
	 *                               each try for an attempt
	 */
	TotpDisableResult turnOff(UserPrincipal principal, String password, String code) {
		Optional<UserDocument> found = users.findById(principal.userId());
		if (found.isEmpty()) {
			return new TotpDisableResult.Refused(DisableRefusal.USER_DELETED, "the OpenCelium user "
					+ principal.userId() + " of the session " + principal.sessionId() + " does not exist");
		}
		UserDocument user = found.get();
		if (!user.isTotpOn()) {
			return new TotpDisableResult.Refused(DisableRefusal.TOTP_OFF,
					"the OpenCelium user " + user.id() + " has TOTP off");
		}
		if (!passwordMatches(user, password)) {
			return new TotpDisableResult.Refused(DisableRefusal.WRONG_PASSWORD,
					"the password of the OpenCelium user " + user.id() + " is not correct");
		}
		int limit = settings.integer(TotpConfig.MAX_WRONG_CODES);
		Optional<TotpBlock> attempt;
		try {
			attempt = userTotp.takeTotpAttempt(user.id(), limit);
		}
		catch (NoSuchElementException ex) {
			return new TotpDisableResult.Refused(DisableRefusal.TOTP_OFF,
					"the OpenCelium user " + user.id() + " does not exist or turned TOTP off");
		}
		if (attempt.isEmpty()) {
			return new TotpDisableResult.Refused(DisableRefusal.BLOCKED,
					"the TOTP block of the OpenCelium user " + user.id() + " refuses the code");
		}
		var disable = new CodeDisable(user, code, attempt.get(), limit);
		TotpDisableResult result = RecoveryCodes.hasTheForm(code) ? turnOffWithRecoveryCode(disable)
				: turnOffWithTotpCode(disable);
		if (result instanceof TotpDisableResult.TurnedOff) {
			deleteTotpDataQuietly(user.totp());
		}
		return result;
	}

	/** Compares the password with the password hash of the user, and zeroes the characters that it copied. */
	private boolean passwordMatches(UserDocument user, String password) {
		char[] given = password.toCharArray();
		try {
			return passwordEncoder.matches(CharBuffer.wrap(given), user.passwordHash());
		}
		finally {
			Arrays.fill(given, '\0');
		}
	}

	private TotpDisableResult turnOffWithTotpCode(CodeDisable disable) {
		UserDocument user = disable.user();
		OptionalLong timeStep = acceptedTimeStepUnlessDeleted(user, disable.code());
		if (timeStep.isEmpty()) {
			return wrongDisableCode(disable, "the TOTP code of the OpenCelium user " + user.id() + " is not correct");
		}
		if (!userTotp.turnOffTotpWithTimeStep(user.id(), user.totp().secret(), timeStep.getAsLong())) {
			return wrongDisableCode(disable, "the TOTP code of the OpenCelium user " + user.id()
					+ " was accepted before, the TOTP data changed, or the TOTP block started");
		}
		return new TotpDisableResult.TurnedOff();
	}

	private TotpDisableResult turnOffWithRecoveryCode(CodeDisable disable) {
		UserDocument user = disable.user();
		Optional<SecretReference> recoveryCode = recoveryCodeLookup.unusedRecoveryCode(user, disable.code());
		if (recoveryCode.isEmpty()) {
			return wrongDisableCode(disable,
					"the recovery code of the OpenCelium user " + user.id() + " is not correct or was used");
		}
		if (!userTotp.turnOffTotpWithRecoveryCode(user.id(), user.totp().secret(), recoveryCode.get())) {
			return wrongDisableCode(disable, "another request used the recovery code of the OpenCelium user "
					+ user.id() + " first, the TOTP data changed, or the TOTP block started");
		}
		return new TotpDisableResult.TurnedOff();
	}

	/**
	 * The time step whose TOTP code is the code, as {@link TotpCodes#acceptedTimeStep} gives it. The secret storage
	 * stops with an {@link IllegalStateException} for a secret that does not exist: another request turned TOTP off
	 * after the read and deleted the TOTP secret, and then the code is a wrong one. Another cause of that error stays
	 * an error.
	 */
	private OptionalLong acceptedTimeStepUnlessDeleted(UserDocument user, String code) {
		try {
			return totpCodes.acceptedTimeStep(user.totp().secret(), code, clock.instant());
		}
		catch (IllegalStateException ex) {
			if (userTotp.holdsTotpSecret(user.id(), user.totp().secret())) {
				throw ex;
			}
			return OptionalLong.empty();
		}
	}

	/**
	 * The refusal for a wrong code of an end of TOTP: the attempt of the request already counts, so the wrong code
	 * gets the result of the block only when its attempt reached the limit, and then it also starts the block.
	 */
	private TotpDisableResult.Refused wrongDisableCode(CodeDisable disable, String reason) {
		boolean blocked = userTotp.endTotpAttemptWithWrongCode(disable.user().id(), disable.attempt(), disable.limit());
		return blocked ? new TotpDisableResult.Refused(DisableRefusal.BLOCKED, reason + "; the TOTP block started")
				: new TotpDisableResult.Refused(DisableRefusal.WRONG_CODE, reason);
	}

	/**
	 * Deletes the secrets of the TOTP data that the read of the user held: each recovery code that was unused then, and
	 * the TOTP secret. A recovery code that a login used meanwhile has no secret any more, and a delete of a secret
	 * that does not exist changes nothing.
	 */
	private void deleteTotpDataQuietly(UserDocument.Totp totp) {
		List<SecretReference> references = new ArrayList<>(totp.recoveryCodes());
		references.add(totp.secret());
		for (SecretReference reference : references) {
			deleteQuietly(reference, "The secret " + reference + " of the TOTP data");
		}
	}

	/**
	 * Deletes a secret that no user document holds any more. A delete that fails stops nothing and writes a warning.
	 *
	 * @param reference the secret reference of the secret
	 * @param name      the start of the warning: the kind of the secret with its reference, and no plaintext
	 */
	private void deleteQuietly(SecretReference reference, String name) {
		try {
			secrets.delete(reference);
		}
		catch (RuntimeException ex) {
			log.warn(name + " did not delete; its ciphertext stays without a reference.", ex);
		}
	}

	/**
	 * The state of 1 end of a login after its attempt: the code is sensitive, so {@link #toString()} shows none of the
	 * values.
	 *
	 * @param challenge the challenge record of the TOTP challenge
	 * @param user      the user of the TOTP challenge, with TOTP on
	 * @param code      the code of the request
	 * @param attempt   the state of the TOTP block that holds the attempt of the request
	 * @param limit     the limit of the wrong codes that the request read, for the end of its attempt
	 */
	private record CodeLogin(TotpChallengeRecord challenge, UserDocument user, String code, TotpBlock attempt,
			int limit) {

		@Override
		public String toString() {
			return "CodeLogin[user=" + user.id() + "]";
		}

	}

	/**
	 * The state of 1 end of TOTP after its attempt: the code is sensitive, so {@link #toString()} shows none of the
	 * values.
	 *
	 * @param user    the user of the session, with TOTP on
	 * @param code    the code of the request
	 * @param attempt the state of the TOTP block that holds the attempt of the request
	 * @param limit   the limit of the wrong codes that the request read, for the end of its attempt
	 */
	private record CodeDisable(UserDocument user, String code, TotpBlock attempt, int limit) {

		@Override
		public String toString() {
			return "CodeDisable[user=" + user.id() + "]";
		}

	}

}
