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
import io.opencelium.core.user.TotpState;
import io.opencelium.core.user.UserAccount;
import io.opencelium.core.user.UserService;
import io.opencelium.core.user.UserTotpService;

@Service
final class TotpService {

	private static final int SETUP_ATTEMPTS = 3;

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

	TotpLoginResult login(String totpChallenge, String code) {
		if (mode == DeploymentMode.CLOUD) {
			return new TotpLoginResult.Refused(LoginRefusal.TOTP_NOT_AVAILABLE, "the deployment mode is cloud");
		}
		Optional<TotpChallengeRecord> challenge = challenges.find(totpChallenge);
		if (challenge.isEmpty()) {
			return new TotpLoginResult.Refused(LoginRefusal.CHALLENGE_ENDED,
					"the TOTP challenge is unknown or reached its end");
		}
		Optional<UserAccount> found = users.findById(challenge.get().userId()).filter(UserAccount::isTotpOn);
		if (found.isEmpty()) {
			return new TotpLoginResult.Refused(LoginRefusal.CHALLENGE_ENDED, "the OpenCelium user "
					+ challenge.get().userId() + " of the TOTP challenge does not exist or has TOTP off");
		}
		UserAccount user = found.get();
		int limit = settings.integer(TotpConfig.MAX_WRONG_CODES);
		Optional<TotpBlock> attempt;
		try {
			// Before the comparison: the attempt counts as a wrong code until a correct code sets the count to 0, so
			// that many requests at the same time cannot compare more codes than the limit.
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
		UserAccount user = login.user();
		OptionalLong timeStep;
		try {
			timeStep = totpCodes.acceptedTimeStep(user.totp().secret(), login.code(), clock.instant());
		}
		catch (IllegalStateException ex) {
			// The secret storage gives this exception also for a secret that does not exist: another request can have
			// turned off TOTP and deleted the TOTP secret after the read of the user.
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

	private TotpLoginResult loginWithRecoveryCode(CodeLogin login) {
		UserAccount user = login.user();
		Optional<SecretReference> recoveryCode = recoveryCodeLookup.unusedRecoveryCode(user, login.code());
		if (recoveryCode.isEmpty()) {
			return wrongLoginCode(login,
					"the recovery code of the OpenCelium user " + user.id() + " is not correct or was used");
		}
		// The code is correct: a refusal for another reason below must not leave the attempt counted as a wrong code.
		if (!userTotp.resetWrongTotpCodes(user.id())) {
			return wrongLoginCode(login, "the TOTP block of the OpenCelium user " + user.id()
					+ " started after the recovery code was compared");
		}
		Optional<TotpLoginResult.Refused> refusal = refusalAfterACorrectCode(login);
		if (refusal.isPresent()) {
			return refusal.get();
		}
		// Last, so that a locked user or a used TOTP challenge does not cost the person a recovery code.
		if (!userTotp.useRecoveryCode(user.id(), recoveryCode.get())) {
			return wrongLoginCode(login, "another request used the recovery code of the OpenCelium user " + user.id()
					+ " first, or the TOTP block started");
		}
		deleteQuietly(recoveryCode.get(), "The recovery code secret " + recoveryCode.get());
		return startSession(user);
	}

	private TotpLoginResult.Refused wrongLoginCode(CodeLogin login, String reason) {
		boolean blocked = userTotp.endTotpAttemptWithWrongCode(login.user().id(), login.attempt(), login.limit());
		return blocked ? new TotpLoginResult.Refused(LoginRefusal.BLOCKED, reason + "; the TOTP block started")
				: new TotpLoginResult.Refused(LoginRefusal.WRONG_CODE, reason);
	}

	private Optional<TotpLoginResult.Refused> refusalAfterACorrectCode(CodeLogin login) {
		UserAccount user = login.user();
		// Only after a correct code: a wrong code must not show that the user is locked.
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

	private TotpLoginResult startSession(UserAccount user) {
		var authenticated = new AuthenticatedUser(user.id(), user.tenantId(), user.roles());
		return new TotpLoginResult.SessionStarted(sessions.start(authenticated));
	}

	TotpSetupResult startSetup(UserPrincipal principal) {
		if (mode == DeploymentMode.CLOUD) {
			return new TotpSetupResult.Refused(SetupRefusal.TOTP_NOT_AVAILABLE, "the deployment mode is cloud");
		}
		for (int attempt = 0; attempt < SETUP_ATTEMPTS; attempt++) {
			Optional<UserAccount> found = users.findById(principal.userId());
			if (found.isEmpty()) {
				return new TotpSetupResult.Refused(SetupRefusal.USER_DELETED, "the OpenCelium user "
						+ principal.userId() + " of the session " + principal.sessionId() + " does not exist");
			}
			UserAccount user = found.get();
			if (!user.local()) {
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

	private Optional<NewTotpSecret> replaceSetupSecret(UserPrincipal principal, UserAccount user) {
		SecretReference replaced = user.totp() == null ? null : user.totp().secret();
		NewTotpSecret created = totpSecrets.create(principal.tenantId(), user.username());
		// After an exception, both secrets stay: the update can have changed the user before the error.
		if (!userTotp.startTotpSetup(user.id(), replaced, created.reference())) {
			deleteQuietly(created.reference(), "The TOTP secret " + created.reference());
			return Optional.empty();
		}
		if (replaced != null) {
			deleteQuietly(replaced, "The TOTP secret " + replaced);
		}
		return Optional.of(created);
	}

	TotpConfirmResult confirmSetup(UserPrincipal principal, String code) {
		for (int attempt = 0; attempt < CONFIRM_ATTEMPTS; attempt++) {
			Optional<UserAccount> found = users.findById(principal.userId());
			if (found.isEmpty()) {
				return new TotpConfirmResult.Refused(ConfirmRefusal.USER_DELETED, "the OpenCelium user "
						+ principal.userId() + " of the session " + principal.sessionId() + " does not exist");
			}
			UserAccount user = found.get();
			UserAccount.Totp totp = user.totp();
			if (totp == null || totp.state() != TotpState.SETUP) {
				return new TotpConfirmResult.Refused(ConfirmRefusal.NO_SETUP,
						"the OpenCelium user " + user.id() + " has no unconfirmed TOTP setup");
			}
			OptionalLong timeStep;
			try {
				timeStep = totpCodes.acceptedTimeStep(totp.secret(), code, clock.instant());
			}
			catch (IllegalStateException ex) {
				// The secret storage gives this exception also for a secret that does not exist: a second setup can
				// have replaced the TOTP secret and deleted it after the read of the user.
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
			// With the time step, so that a login does not accept the same TOTP code again.
			if (turnOn(principal.tenantId(), user.id(), totp.secret(), codes, timeStep.getAsLong())) {
				return new TotpConfirmResult.TurnedOn(codes);
			}
		}
		throw new IllegalStateException("The TOTP confirmation of the OpenCelium user " + principal.userId()
				+ " did not finish after " + CONFIRM_ATTEMPTS + " attempts: the user changed on each attempt.");
	}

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
		// After an exception, the secrets stay: the update can have changed the user before the error, and the user
		// would then have references to secrets that do not exist.
		if (userTotp.turnOnTotp(userId, setupSecret, references, timeStep)) {
			return true;
		}
		deleteRecoveryCodesQuietly(references);
		return false;
	}

	private boolean setupChanged(String userId, SecretReference setupSecret) {
		return users.findById(userId)
			.map(user -> user.totp() == null || user.totp().state() != TotpState.SETUP
					|| !setupSecret.equals(user.totp().secret()))
			.orElse(true);
	}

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

	TotpDisableResult turnOff(UserPrincipal principal, String password, String code) {
		Optional<UserAccount> found = users.findById(principal.userId());
		if (found.isEmpty()) {
			return new TotpDisableResult.Refused(DisableRefusal.USER_DELETED, "the OpenCelium user "
					+ principal.userId() + " of the session " + principal.sessionId() + " does not exist");
		}
		UserAccount user = found.get();
		if (!user.isTotpOn()) {
			return new TotpDisableResult.Refused(DisableRefusal.TOTP_OFF,
					"the OpenCelium user " + user.id() + " has TOTP off");
		}
		// Before the attempt: a person who has only a session JWT must not be able to start the TOTP block of the user.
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

	private boolean passwordMatches(UserAccount user, String password) {
		char[] given = password.toCharArray();
		try {
			return passwordEncoder.matches(CharBuffer.wrap(given), user.passwordHash());
		}
		finally {
			Arrays.fill(given, '\0');
		}
	}

	private TotpDisableResult turnOffWithTotpCode(CodeDisable disable) {
		UserAccount user = disable.user();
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
		UserAccount user = disable.user();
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

	private OptionalLong acceptedTimeStepUnlessDeleted(UserAccount user, String code) {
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

	private TotpDisableResult.Refused wrongDisableCode(CodeDisable disable, String reason) {
		boolean blocked = userTotp.endTotpAttemptWithWrongCode(disable.user().id(), disable.attempt(), disable.limit());
		return blocked ? new TotpDisableResult.Refused(DisableRefusal.BLOCKED, reason + "; the TOTP block started")
				: new TotpDisableResult.Refused(DisableRefusal.WRONG_CODE, reason);
	}

	private void deleteTotpDataQuietly(UserAccount.Totp totp) {
		List<SecretReference> references = new ArrayList<>(totp.recoveryCodes());
		references.add(totp.secret());
		for (SecretReference reference : references) {
			deleteQuietly(reference, "The secret " + reference + " of the TOTP data");
		}
	}

	private void deleteQuietly(SecretReference reference, String name) {
		try {
			secrets.delete(reference);
		}
		catch (RuntimeException ex) {
			log.warn(name + " did not delete; its ciphertext stays without a reference.", ex);
		}
	}

	private record CodeLogin(TotpChallengeRecord challenge, UserAccount user, String code, TotpBlock attempt,
			int limit) {

		@Override
		public String toString() {
			return "CodeLogin[user=" + user.id() + "]";
		}

	}

	private record CodeDisable(UserAccount user, String code, TotpBlock attempt, int limit) {

		@Override
		public String toString() {
			return "CodeDisable[user=" + user.id() + "]";
		}

	}

}
