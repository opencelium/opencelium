package io.opencelium.core.auth.totp;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.auth.session.AuthenticatedUser;
import io.opencelium.core.auth.session.IssuedTokens;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

/**
 * The results of the TOTP service that no request can show, and the order of its steps. A request cannot place a
 * change of the user between 2 steps of an operation, delete the user of a session JWT that is still valid in the same
 * step, or make the secret store fail. The end of TOTP gives 2 refusals, for the password and for the code, that get
 * the same response. The endpoint tests show each other result.
 * <p>
 * The users, the secret store, the comparison of the TOTP codes and the sessions are mocks. The comparison of the
 * recovery codes and of the password is the real one.
 */
@ExtendWith(MockitoExtension.class)
class TotpServiceTest {

	private static final PasswordEncoder PASSWORD_ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

	private static final String PASSWORD = "Judy-Password-1";

	private static final String PASSWORD_HASH = PASSWORD_ENCODER.encode(PASSWORD);

	private static final String USER_ID = "user-1";

	private static final String TOTP_CHALLENGE = "totp-challenge-1";

	private static final String TOTP_CODE = "123456";

	private static final String RECOVERY_CODE = "0123456789";

	private static final long TIME_STEP = 59_000_000L;

	/** The limit of the wrong codes that the settings give. */
	private static final int LIMIT = 5;

	private static final Instant NOW = Instant.parse("2026-11-20T10:00:10Z");

	private static final SecretReference TOTP_SECRET = new SecretReference(TenantId.SELF_HOST, "totp-secret-1");

	private static final SecretReference OTHER_TOTP_SECRET = new SecretReference(TenantId.SELF_HOST, "totp-secret-2");

	private static final SecretReference RECOVERY_SECRET = new SecretReference(TenantId.SELF_HOST, "recovery-code-1");

	private static final TotpChallengeRecord CHALLENGE = new TotpChallengeRecord("challenge-record-1",
			TenantId.SELF_HOST.value(), "challenge-hash-1", USER_ID, NOW.plusSeconds(60));

	/** The state of the TOTP block that holds the attempt of the request. */
	private static final TotpBlock ATTEMPT = new TotpBlock(1, null);

	@Mock
	private TotpChallenges challenges;

	@Mock
	private UserService users;

	@Mock
	private UserTotpService userTotp;

	@Mock
	private TotpSecrets totpSecrets;

	@Mock
	private TotpCodes totpCodes;

	@Mock
	private SecretProvider secrets;

	@Mock
	private SettingReader settings;

	@Mock
	private SessionService sessions;

	private final UserPrincipal principal = new UserPrincipal(USER_ID, TenantId.SELF_HOST, "session-1", Set.of());

	@Test
	void loginReadsNoTenantDocumentWhenTheModeIsCloud() {
		TotpLoginResult result = service(DeploymentMode.CLOUD).login(TOTP_CHALLENGE, TOTP_CODE);

		assertThat(result).isEqualTo(
				new TotpLoginResult.Refused(LoginRefusal.TOTP_NOT_AVAILABLE, "the deployment mode is cloud"));
		verifyNoInteractions(challenges, users, userTotp, settings, totpCodes, secrets, sessions);
	}

	@Test
	void loginStartsTheSessionOnlyAfterEachStepOfACorrectTotpCode() {
		var tokens = new IssuedTokens(null, null);
		givenALoginWithAnAttempt(aUserWithTotpOn());
		given(totpCodes.acceptedTimeStep(TOTP_SECRET, TOTP_CODE, NOW)).willReturn(OptionalLong.of(TIME_STEP));
		given(userTotp.useTotpTimeStep(USER_ID, TOTP_SECRET, TIME_STEP)).willReturn(true);
		given(challenges.use(CHALLENGE)).willReturn(true);
		given(sessions.start(new AuthenticatedUser(USER_ID, TenantId.SELF_HOST, Set.of("ADMIN")))).willReturn(tokens);

		TotpLoginResult result = selfHost().login(TOTP_CHALLENGE, TOTP_CODE);

		assertThat(result).isEqualTo(new TotpLoginResult.SessionStarted(tokens));
		InOrder steps = inOrder(userTotp, totpCodes, challenges, sessions);
		steps.verify(userTotp).takeTotpAttempt(USER_ID, LIMIT);
		steps.verify(totpCodes).acceptedTimeStep(TOTP_SECRET, TOTP_CODE, NOW);
		steps.verify(userTotp).useTotpTimeStep(USER_ID, TOTP_SECRET, TIME_STEP);
		steps.verify(challenges).use(CHALLENGE);
		steps.verify(sessions).start(any());
		verifyNoInteractions(secrets);
	}

	@Test
	void loginUsesTheRecoveryCodeOnlyAfterTheTotpChallengeWhenTheRecoveryCodeIsUnused() {
		var tokens = new IssuedTokens(null, null);
		givenALoginWithAnAttempt(aUserWithTotpOn());
		givenTheStoredRecoveryCode();
		given(userTotp.resetWrongTotpCodes(USER_ID)).willReturn(true);
		given(challenges.use(CHALLENGE)).willReturn(true);
		given(userTotp.useRecoveryCode(USER_ID, RECOVERY_SECRET)).willReturn(true);
		given(sessions.start(new AuthenticatedUser(USER_ID, TenantId.SELF_HOST, Set.of("ADMIN")))).willReturn(tokens);

		TotpLoginResult result = selfHost().login(TOTP_CHALLENGE, RECOVERY_CODE);

		assertThat(result).isEqualTo(new TotpLoginResult.SessionStarted(tokens));
		InOrder steps = inOrder(userTotp, secrets, challenges, sessions);
		steps.verify(userTotp).takeTotpAttempt(USER_ID, LIMIT);
		steps.verify(secrets).read(RECOVERY_SECRET);
		steps.verify(userTotp).resetWrongTotpCodes(USER_ID);
		steps.verify(challenges).use(CHALLENGE);
		steps.verify(userTotp).useRecoveryCode(USER_ID, RECOVERY_SECRET);
		steps.verify(secrets).delete(RECOVERY_SECRET);
		steps.verify(sessions).start(any());
		verifyNoInteractions(totpCodes);
	}

	@Test
	void loginGivesChallengeEndedAndComparesNoCodeWhenTheUserTurnsTotpOffBetweenTheReadAndTheAttempt() {
		givenALoginOf(aUserWithTotpOn());
		given(userTotp.takeTotpAttempt(USER_ID, LIMIT))
			.willThrow(new NoSuchElementException("No user with TOTP on and the id " + USER_ID + "."));

		TotpLoginResult result = selfHost().login(TOTP_CHALLENGE, TOTP_CODE);

		assertThat(result).isEqualTo(new TotpLoginResult.Refused(LoginRefusal.CHALLENGE_ENDED,
				"the OpenCelium user user-1 does not exist or turned TOTP off"));
		verify(challenges, never()).use(any());
		verifyNoInteractions(totpCodes, secrets, sessions);
	}

	@Test
	void loginStopsWithTheErrorOfTheSecretStoreWhenTheUserStillHoldsTheTotpSecret() {
		var failure = new IllegalStateException("The secret store failed.");
		givenALoginWithAnAttempt(aUserWithTotpOn());
		given(totpCodes.acceptedTimeStep(TOTP_SECRET, TOTP_CODE, NOW)).willThrow(failure);
		given(userTotp.holdsTotpSecret(USER_ID, TOTP_SECRET)).willReturn(true);

		assertThatThrownBy(() -> selfHost().login(TOTP_CHALLENGE, TOTP_CODE)).isSameAs(failure);
		verify(userTotp, never()).endTotpAttemptWithWrongCode(anyString(), any(), anyInt());
		verify(challenges, never()).use(any());
		verifyNoInteractions(sessions);
	}

	@Test
	void loginGivesWrongCodeAndKeepsTheRecoveryCodeWhenTheTotpBlockStartsAfterTheComparisonOfTheRecoveryCode() {
		givenALoginWithAnAttempt(aUserWithTotpOn());
		givenTheStoredRecoveryCode();
		given(userTotp.resetWrongTotpCodes(USER_ID)).willReturn(false);
		given(userTotp.endTotpAttemptWithWrongCode(USER_ID, ATTEMPT, LIMIT)).willReturn(false);

		TotpLoginResult result = selfHost().login(TOTP_CHALLENGE, RECOVERY_CODE);

		assertThat(result).isEqualTo(new TotpLoginResult.Refused(LoginRefusal.WRONG_CODE,
				"the TOTP block of the OpenCelium user user-1 started after the recovery code was compared"));
		verify(challenges, never()).use(any());
		verify(userTotp, never()).useRecoveryCode(anyString(), any());
		verify(secrets, never()).delete(any());
		verifyNoInteractions(sessions);
	}

	@Test
	void loginStartsTheSessionWhenTheDeleteOfTheUsedRecoveryCodeFails() {
		var tokens = new IssuedTokens(null, null);
		givenALoginWithAnAttempt(aUserWithTotpOn());
		givenTheStoredRecoveryCode();
		given(userTotp.resetWrongTotpCodes(USER_ID)).willReturn(true);
		given(challenges.use(CHALLENGE)).willReturn(true);
		given(userTotp.useRecoveryCode(USER_ID, RECOVERY_SECRET)).willReturn(true);
		willThrow(new IllegalStateException("The secret store failed.")).given(secrets).delete(RECOVERY_SECRET);
		given(sessions.start(any())).willReturn(tokens);

		TotpLoginResult result = selfHost().login(TOTP_CHALLENGE, RECOVERY_CODE);

		assertThat(result).isEqualTo(new TotpLoginResult.SessionStarted(tokens));
	}

	@Test
	void startSetupReadsNoUserWhenTheModeIsCloud() {
		TotpSetupResult result = service(DeploymentMode.CLOUD).startSetup(principal);

		assertThat(result).isEqualTo(
				new TotpSetupResult.Refused(SetupRefusal.TOTP_NOT_AVAILABLE, "the deployment mode is cloud"));
		verifyNoInteractions(users, userTotp, totpSecrets, secrets);
	}

	@Test
	void startSetupGivesUserDeletedAndMakesNoTotpSecretWhenTheUserOfTheSessionDoesNotExist() {
		given(users.findById(USER_ID)).willReturn(Optional.empty());

		TotpSetupResult result = selfHost().startSetup(principal);

		assertThat(result).isEqualTo(new TotpSetupResult.Refused(SetupRefusal.USER_DELETED,
				"the OpenCelium user user-1 of the session session-1 does not exist"));
		verifyNoInteractions(totpSecrets, secrets);
	}

	@Test
	void startSetupReadsTheUserAgainAndDeletesTheUnusedTotpSecretWhenAnotherRequestChangedTheUser() {
		NewTotpSecret first = aNewTotpSecret("totp-secret-3");
		NewTotpSecret second = aNewTotpSecret("totp-secret-4");
		given(users.findById(USER_ID)).willReturn(Optional.of(aUser(null)),
				Optional.of(aUser(new UserDocument.Totp(UserDocument.TotpState.SETUP, OTHER_TOTP_SECRET))));
		given(totpSecrets.create(TenantId.SELF_HOST, "judy")).willReturn(first, second);
		given(userTotp.startTotpSetup(USER_ID, null, first.reference())).willReturn(false);
		given(userTotp.startTotpSetup(USER_ID, OTHER_TOTP_SECRET, second.reference())).willReturn(true);

		TotpSetupResult result = selfHost().startSetup(principal);

		assertThat(result).isEqualTo(new TotpSetupResult.Started(second));
		InOrder deletes = inOrder(secrets);
		deletes.verify(secrets).delete(first.reference());
		deletes.verify(secrets).delete(OTHER_TOTP_SECRET);
		verifyNoMoreInteractions(secrets);
	}

	@Test
	void startSetupStopsWithAnErrorAndKeepsNoNewTotpSecretWhenTheUserChangesOnEachTry() {
		given(users.findById(USER_ID)).willReturn(Optional.of(aUser(null)));
		given(totpSecrets.create(TenantId.SELF_HOST, "judy")).willReturn(aNewTotpSecret("totp-secret-3"),
				aNewTotpSecret("totp-secret-4"), aNewTotpSecret("totp-secret-5"));
		given(userTotp.startTotpSetup(eq(USER_ID), any(), any())).willReturn(false);

		assertThatIllegalStateException().isThrownBy(() -> selfHost().startSetup(principal))
			.withMessage("The TOTP setup of the OpenCelium user user-1 did not start after 3 attempts: the user"
					+ " changed on each attempt.");
		verify(secrets).delete(new SecretReference(TenantId.SELF_HOST, "totp-secret-3"));
		verify(secrets).delete(new SecretReference(TenantId.SELF_HOST, "totp-secret-4"));
		verify(secrets).delete(new SecretReference(TenantId.SELF_HOST, "totp-secret-5"));
		verifyNoMoreInteractions(secrets);
	}

	@Test
	void confirmSetupGivesUserDeletedAndComparesNoCodeWhenTheUserOfTheSessionDoesNotExist() {
		given(users.findById(USER_ID)).willReturn(Optional.empty());

		TotpConfirmResult result = selfHost().confirmSetup(principal, TOTP_CODE);

		assertThat(result).isEqualTo(new TotpConfirmResult.Refused(ConfirmRefusal.USER_DELETED,
				"the OpenCelium user user-1 of the session session-1 does not exist"));
		verifyNoInteractions(totpCodes, secrets);
	}

	@Test
	void confirmSetupDeletesTheNewRecoveryCodesAndReadsTheUserAgainWhenTheUpdateDoesNotChangeTheUser() {
		List<SecretReference> stored = new ArrayList<>();
		given(users.findById(USER_ID)).willReturn(
				Optional.of(aUser(new UserDocument.Totp(UserDocument.TotpState.SETUP, TOTP_SECRET))),
				Optional.of(aUserWithTotpOn()));
		given(totpCodes.acceptedTimeStep(TOTP_SECRET, TOTP_CODE, NOW)).willReturn(OptionalLong.of(TIME_STEP));
		given(secrets.store(eq(TenantId.SELF_HOST), any())).willAnswer(call -> {
			var reference = new SecretReference(TenantId.SELF_HOST, "new-recovery-code-" + stored.size());
			stored.add(reference);
			return reference;
		});
		given(userTotp.turnOnTotp(eq(USER_ID), eq(TOTP_SECRET), anyList(), anyLong())).willReturn(false);

		TotpConfirmResult result = selfHost().confirmSetup(principal, TOTP_CODE);

		assertThat(result).isEqualTo(new TotpConfirmResult.Refused(ConfirmRefusal.NO_SETUP,
				"the OpenCelium user user-1 has no unconfirmed TOTP setup"));
		assertThat(stored).as("the secrets of the new recovery codes").hasSize(RecoveryCodes.CODES);
		verify(userTotp).turnOnTotp(USER_ID, TOTP_SECRET, stored, TIME_STEP);
		stored.forEach(reference -> verify(secrets).delete(reference));
	}

	@Test
	void theRecoveryCodesAreNotInTheTextOfTheResult() {
		assertThat(new TotpConfirmResult.TurnedOn(List.of(RECOVERY_CODE))).asString().doesNotContain(RECOVERY_CODE);
	}

	@Test
	void turnOffGivesUserDeletedWhenTheUserOfTheSessionDoesNotExist() {
		given(users.findById(USER_ID)).willReturn(Optional.empty());

		TotpDisableResult result = selfHost().turnOff(principal, PASSWORD, TOTP_CODE);

		assertThat(result).isEqualTo(new TotpDisableResult.Refused(DisableRefusal.USER_DELETED,
				"the OpenCelium user user-1 of the session session-1 does not exist"));
		verifyNoInteractions(settings, totpCodes, secrets);
	}

	@Test
	void turnOffGivesWrongPasswordAndTakesNoAttemptWhenThePasswordIsWrong() {
		given(users.findById(USER_ID)).willReturn(Optional.of(aUserWithTotpOn()));

		TotpDisableResult result = selfHost().turnOff(principal, "not-the-password", TOTP_CODE);

		assertThat(result).isEqualTo(new TotpDisableResult.Refused(DisableRefusal.WRONG_PASSWORD,
				"the password of the OpenCelium user user-1 is not correct"));
		verify(userTotp, never()).takeTotpAttempt(anyString(), anyInt());
		verifyNoInteractions(settings, totpCodes, secrets);
	}

	@Test
	void turnOffGivesWrongCodeAndKeepsTheTotpDataWhenThePasswordIsCorrectAndTheTotpCodeIsWrong() {
		givenAnEndOfTotpWithAnAttempt();
		given(totpCodes.acceptedTimeStep(TOTP_SECRET, TOTP_CODE, NOW)).willReturn(OptionalLong.empty());
		given(userTotp.endTotpAttemptWithWrongCode(USER_ID, ATTEMPT, LIMIT)).willReturn(false);

		TotpDisableResult result = selfHost().turnOff(principal, PASSWORD, TOTP_CODE);

		assertThat(result).isEqualTo(new TotpDisableResult.Refused(DisableRefusal.WRONG_CODE,
				"the TOTP code of the OpenCelium user user-1 is not correct"));
		verify(userTotp, never()).turnOffTotpWithTimeStep(anyString(), any(), anyLong());
		verifyNoInteractions(secrets);
	}

	@Test
	void turnOffGivesTotpOffAndComparesNoCodeWhenTheUserTurnsTotpOffBetweenTheReadAndTheAttempt() {
		given(users.findById(USER_ID)).willReturn(Optional.of(aUserWithTotpOn()));
		given(settings.integer(TotpConfig.MAX_WRONG_CODES)).willReturn(LIMIT);
		given(userTotp.takeTotpAttempt(USER_ID, LIMIT))
			.willThrow(new NoSuchElementException("No user with TOTP on and the id " + USER_ID + "."));

		TotpDisableResult result = selfHost().turnOff(principal, PASSWORD, TOTP_CODE);

		assertThat(result).isEqualTo(new TotpDisableResult.Refused(DisableRefusal.TOTP_OFF,
				"the OpenCelium user user-1 does not exist or turned TOTP off"));
		verifyNoInteractions(totpCodes, secrets);
	}

	@Test
	void turnOffGivesWrongCodeAndDeletesNoSecretWhenAnotherRequestDeletedTheTotpSecretBeforeTheComparison() {
		givenAnEndOfTotpWithAnAttempt();
		given(totpCodes.acceptedTimeStep(TOTP_SECRET, TOTP_CODE, NOW))
			.willThrow(new IllegalStateException("The secret " + TOTP_SECRET + " does not exist."));
		given(userTotp.holdsTotpSecret(USER_ID, TOTP_SECRET)).willReturn(false);
		given(userTotp.endTotpAttemptWithWrongCode(USER_ID, ATTEMPT, LIMIT)).willReturn(false);

		TotpDisableResult result = selfHost().turnOff(principal, PASSWORD, TOTP_CODE);

		assertThat(result).isEqualTo(new TotpDisableResult.Refused(DisableRefusal.WRONG_CODE,
				"the TOTP code of the OpenCelium user user-1 is not correct"));
		verify(userTotp, never()).turnOffTotpWithTimeStep(anyString(), any(), anyLong());
		verifyNoInteractions(secrets);
	}

	@Test
	void turnOffStopsWithTheErrorOfTheSecretStoreWhenTheUserStillHoldsTheTotpSecret() {
		var failure = new IllegalStateException("The secret store failed.");
		givenAnEndOfTotpWithAnAttempt();
		given(totpCodes.acceptedTimeStep(TOTP_SECRET, TOTP_CODE, NOW)).willThrow(failure);
		given(userTotp.holdsTotpSecret(USER_ID, TOTP_SECRET)).willReturn(true);

		assertThatThrownBy(() -> selfHost().turnOff(principal, PASSWORD, TOTP_CODE)).isSameAs(failure);
		verify(userTotp, never()).endTotpAttemptWithWrongCode(anyString(), any(), anyInt());
		verifyNoInteractions(secrets);
	}

	@Test
	void turnOffDeletesTheSecretsOfTheTotpDataOnlyAfterTheUpdateOfTheUser() {
		givenAnEndOfTotpWithAnAttempt();
		given(totpCodes.acceptedTimeStep(TOTP_SECRET, TOTP_CODE, NOW)).willReturn(OptionalLong.of(TIME_STEP));
		given(userTotp.turnOffTotpWithTimeStep(USER_ID, TOTP_SECRET, TIME_STEP)).willReturn(true);

		TotpDisableResult result = selfHost().turnOff(principal, PASSWORD, TOTP_CODE);

		assertThat(result).isEqualTo(new TotpDisableResult.TurnedOff());
		InOrder steps = inOrder(userTotp, totpCodes, secrets);
		steps.verify(userTotp).takeTotpAttempt(USER_ID, LIMIT);
		steps.verify(totpCodes).acceptedTimeStep(TOTP_SECRET, TOTP_CODE, NOW);
		steps.verify(userTotp).turnOffTotpWithTimeStep(USER_ID, TOTP_SECRET, TIME_STEP);
		steps.verify(secrets).delete(RECOVERY_SECRET);
		steps.verify(secrets).delete(TOTP_SECRET);
		verifyNoMoreInteractions(secrets);
	}

	/** The steps of the end of a login before the attempt: the TOTP challenge, its user and the limit. */
	private void givenALoginOf(UserDocument user) {
		given(challenges.find(TOTP_CHALLENGE)).willReturn(Optional.of(CHALLENGE));
		given(users.findById(USER_ID)).willReturn(Optional.of(user));
		given(settings.integer(TotpConfig.MAX_WRONG_CODES)).willReturn(LIMIT);
	}

	private void givenALoginWithAnAttempt(UserDocument user) {
		givenALoginOf(user);
		given(userTotp.takeTotpAttempt(USER_ID, LIMIT)).willReturn(Optional.of(ATTEMPT));
	}

	/** The steps of the end of TOTP before the comparison of the code, for a user with TOTP on. */
	private void givenAnEndOfTotpWithAnAttempt() {
		given(users.findById(USER_ID)).willReturn(Optional.of(aUserWithTotpOn()));
		given(settings.integer(TotpConfig.MAX_WRONG_CODES)).willReturn(LIMIT);
		given(userTotp.takeTotpAttempt(USER_ID, LIMIT)).willReturn(Optional.of(ATTEMPT));
	}

	/** The secret store holds the 1 unused recovery code of the user. */
	private void givenTheStoredRecoveryCode() {
		given(secrets.read(RECOVERY_SECRET)).willReturn(RECOVERY_CODE.getBytes(StandardCharsets.US_ASCII));
	}

	private TotpService selfHost() {
		return service(DeploymentMode.SELF_HOST);
	}

	private TotpService service(DeploymentMode mode) {
		return new TotpService(new OpenCeliumProperties(mode, Path.of("data"), Optional.empty()), challenges, users,
				userTotp, totpSecrets, totpCodes, new RecoveryCodes(), new RecoveryCodeLookup(users, secrets), secrets,
				settings, sessions, PASSWORD_ENCODER, Clock.fixed(NOW, ZoneOffset.UTC));
	}

	/** A local OpenCelium user with TOTP on and 1 unused recovery code. */
	private static UserDocument aUserWithTotpOn() {
		return aUser(new UserDocument.Totp(UserDocument.TotpState.ON, TOTP_SECRET, List.of(RECOVERY_SECRET), 1L));
	}

	/** A local OpenCelium user that is not locked, with the TOTP data; {@code null} for a user without TOTP data. */
	private static UserDocument aUser(UserDocument.Totp totp) {
		return new UserDocument(USER_ID, TenantId.SELF_HOST.value(), "judy", null, PASSWORD_HASH, Set.of("ADMIN"),
				false, NOW, List.of(), totp);
	}

	private static NewTotpSecret aNewTotpSecret(String secretId) {
		return new NewTotpSecret(new SecretReference(TenantId.SELF_HOST, secretId), "not-a-totp-secret",
				URI.create("otpauth://totp/OpenCelium:judy?secret=not-a-totp-secret&issuer=OpenCelium"));
	}

}
