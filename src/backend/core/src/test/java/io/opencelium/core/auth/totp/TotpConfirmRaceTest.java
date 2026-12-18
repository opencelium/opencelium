package io.opencelium.core.auth.totp;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.auth.session.SessionService;
import io.opencelium.core.auth.totp.TotpConfirmResult.ConfirmRefusal;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.secrets.TotpCodes;
import io.opencelium.core.secrets.TotpSecrets;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.user.TotpState;
import io.opencelium.core.user.UserService;
import io.opencelium.core.user.UserTotpService;
import io.opencelium.core.user.UserAccount;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A second TOTP setup of the same OpenCelium user can replace the TOTP secret, and delete it, after a confirmation read
 * the user and before it compared the code. The read of the deleted secret then stops with
 * {@link IllegalStateException}. The confirmation reads the user again and compares the code with the new TOTP secret
 * when the setup changed; when the setup did not change, the error is not a replaced secret, and it stays an error.
 * Both cases need a step between the read of the user and the comparison, which a request cannot place, so the users
 * block and the comparison of the codes are mocks, and the confirmation is the real TOTP service.
 */
class TotpConfirmRaceTest {

	private static final String USER_ID = "user-1";

	private static final String CODE = "123456";

	private static final Instant NOW = Instant.parse("2026-11-20T10:00:10Z");

	private static final SecretReference FIRST_SECRET = new SecretReference(TenantId.SELF_HOST, "totp-secret-1");

	private static final SecretReference SECOND_SECRET = new SecretReference(TenantId.SELF_HOST, "totp-secret-2");

	private final UserService users = mock(UserService.class);

	private final UserTotpService userTotp = mock(UserTotpService.class);

	private final TotpCodes totpCodes = mock(TotpCodes.class);

	private final SecretProvider secrets = mock(SecretProvider.class);

	private final TotpService totp = new TotpService(
			new OpenCeliumProperties(DeploymentMode.SELF_HOST, Path.of("data"), Optional.empty()),
			mock(TotpChallenges.class), users, userTotp, mock(TotpSecrets.class), totpCodes, new RecoveryCodes(),
			new RecoveryCodeLookup(users, secrets), secrets, mock(SettingReader.class), mock(SessionService.class),
			mock(PasswordEncoder.class), Clock.fixed(NOW, ZoneOffset.UTC));

	private final UserPrincipal principal = new UserPrincipal(USER_ID, TenantId.SELF_HOST, "session-1", Set.of());

	@Test
	void confirmComparesTheCodeWithTheNewTotpSecretWhenASecondSetupDeletedTheReadSecret() {
		when(users.findById(USER_ID)).thenReturn(Optional.of(aUserInSetup(FIRST_SECRET)),
				Optional.of(aUserInSetup(SECOND_SECRET)));
		when(totpCodes.acceptedTimeStep(eq(FIRST_SECRET), anyString(), any()))
			.thenThrow(new IllegalStateException("The secret " + FIRST_SECRET + " does not exist."));
		when(totpCodes.acceptedTimeStep(eq(SECOND_SECRET), anyString(), any())).thenReturn(OptionalLong.empty());

		TotpConfirmResult result = totp.confirmSetup(principal, CODE);

		assertThat(result).isInstanceOfSatisfying(TotpConfirmResult.Refused.class,
				refused -> assertThat(refused.refusal()).isEqualTo(ConfirmRefusal.WRONG_CODE));
		verify(totpCodes).acceptedTimeStep(SECOND_SECRET, CODE, NOW);
		verify(userTotp, never()).turnOnTotp(anyString(), any(), anyList(), anyLong());
		verifyNoInteractions(secrets);
	}

	@Test
	void confirmRethrowsTheErrorWhenTheSecretReadFailsAndTheSetupIsUnchanged() {
		var failure = new IllegalStateException("The secret store failed.");
		when(users.findById(USER_ID)).thenReturn(Optional.of(aUserInSetup(FIRST_SECRET)));
		when(totpCodes.acceptedTimeStep(eq(FIRST_SECRET), anyString(), any())).thenThrow(failure);

		assertThatThrownBy(() -> totp.confirmSetup(principal, CODE)).isExactlyInstanceOf(IllegalStateException.class)
			.isSameAs(failure);
		verify(userTotp, never()).turnOnTotp(anyString(), any(), anyList(), anyLong());
		verifyNoInteractions(secrets);
	}

	/** A local OpenCelium user with an unconfirmed TOTP setup of the TOTP secret. */
	private static UserAccount aUserInSetup(SecretReference secret) {
		return new UserAccount(USER_ID, TenantId.SELF_HOST, "judy", null, "{bcrypt}not-a-hash", Set.of(), false, true,
				null, new UserAccount.Totp(TotpState.SETUP, secret, List.of()));
	}

}
