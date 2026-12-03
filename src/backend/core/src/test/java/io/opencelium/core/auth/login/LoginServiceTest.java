package io.opencelium.core.auth.login;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.login.LoginResult.Refusal;
import io.opencelium.core.auth.session.AuthenticatedUser;
import io.opencelium.core.auth.session.IssuedTokens;
import io.opencelium.core.auth.session.SessionService;
import io.opencelium.core.auth.totp.TotpChallenges;
import io.opencelium.core.config.DeploymentMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * A login with a name and a password has 3 results: a session, a TOTP challenge for a user with TOTP on, or a refusal
 * with its reason. Only a correct password reaches the session service or the TOTP challenges. A user that the login
 * cannot read is an error and no refusal.
 */
@ExtendWith(MockitoExtension.class)
class LoginServiceTest {

	private static final PasswordEncoder PASSWORD_ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

	private static final String PASSWORD = "Alice-Password-1";

	private static final String PASSWORD_HASH = PASSWORD_ENCODER.encode(PASSWORD);

	private static final String DAMAGED = "damaged";

	/** The LDAP login strategy of the cases: it refuses each attempt, as without an LDAP configuration. */
	private static final AuthenticationProvider NO_LDAP_CONFIGURATION = new AuthenticationProvider() {

		@Override
		public Authentication authenticate(Authentication attempt) {
			throw new BadCredentialsException("No LDAP configuration.");
		}

		@Override
		public boolean supports(Class<?> authentication) {
			return true;
		}

	};

	@Mock
	private SessionService sessions;

	@Mock
	private TotpChallenges totpChallenges;

	private LoginUser alice = user(false, false);

	private final UserDetailsService userLookup = name -> {
		if (name.equals(DAMAGED)) {
			throw new IllegalStateException("The stored OpenCelium user of a login is damaged.");
		}
		if (!name.equals("alice")) {
			throw new UsernameNotFoundException("No OpenCelium user has this name.");
		}
		return alice;
	};

	@Test
	void loginStartsASessionWhenThePasswordIsCorrectAndTotpIsOff() {
		var tokens = new IssuedTokens(null, null);
		given(sessions.start(new AuthenticatedUser("user-1", TenantId.SELF_HOST, Set.of("ADMIN")))).willReturn(tokens);

		LoginResult result = selfHost().login("alice", PASSWORD);

		assertThat(result).isEqualTo(new LoginResult.SessionStarted(tokens));
		verifyNoInteractions(totpChallenges);
	}

	@Test
	void loginGivesATotpChallengeAndStartsNoSessionWhenTotpIsOn() {
		alice = user(false, true);
		given(totpChallenges.issue(TenantId.SELF_HOST.value(), "user-1")).willReturn("totp-challenge-1");

		LoginResult result = selfHost().login("alice", PASSWORD);

		assertThat(result).isEqualTo(new LoginResult.TotpRequired("totp-challenge-1"));
		verifyNoInteractions(sessions);
	}

	@Test
	void loginIsRefusedWithTheSameReasonWhenTheNameOrThePasswordIsWrong() {
		alice = user(false, true);

		LoginResult wrongPassword = selfHost().login("alice", "not-the-password");
		LoginResult wrongName = selfHost().login("bob", PASSWORD);

		assertThat(wrongPassword).isEqualTo(new LoginResult.Refused(Refusal.WRONG_NAME_OR_PASSWORD));
		assertThat(wrongName).isEqualTo(wrongPassword);
		verifyNoInteractions(sessions, totpChallenges);
	}

	@Test
	void loginIsRefusedAsLockedOnlyWhenThePasswordOfALockedUserIsCorrect() {
		alice = user(true, false);

		LoginResult correctPassword = selfHost().login("alice", PASSWORD);
		LoginResult wrongPassword = selfHost().login("alice", "not-the-password");

		assertThat(correctPassword).isEqualTo(new LoginResult.Refused(Refusal.USER_LOCKED));
		assertThat(wrongPassword).isEqualTo(new LoginResult.Refused(Refusal.WRONG_NAME_OR_PASSWORD));
		verifyNoInteractions(sessions, totpChallenges);
	}

	@Test
	void loginIsRefusedForEachNameAndPasswordWhenTheModeIsCloud() {
		LoginResult result = service(DeploymentMode.CLOUD).login("alice", PASSWORD);

		assertThat(result).isEqualTo(new LoginResult.Refused(Refusal.NO_LOGIN_STRATEGY));
		verifyNoInteractions(sessions, totpChallenges);
	}

	@Test
	void loginStopsWithAnErrorWhenTheUserCannotBeRead() {
		assertThatIllegalStateException().isThrownBy(() -> selfHost().login(DAMAGED, PASSWORD))
			.withMessage("A login stopped: the OpenCelium user of the name cannot be read.")
			.withCauseInstanceOf(IllegalStateException.class);
		verifyNoInteractions(sessions, totpChallenges);
	}

	@Test
	void theTotpChallengeIsNotInTheTextOfTheResult() {
		assertThat(new LoginResult.TotpRequired("totp-challenge-1")).asString().doesNotContain("totp-challenge-1");
	}

	private LoginService selfHost() {
		return service(DeploymentMode.SELF_HOST);
	}

	private LoginService service(DeploymentMode mode) {
		return new LoginService(new LoginStrategies(mode, userLookup, PASSWORD_ENCODER, NO_LDAP_CONFIGURATION), sessions,
				totpChallenges);
	}

	private static LoginUser user(boolean locked, boolean totpOn) {
		return new LoginUser("user-1", TenantId.SELF_HOST, "alice", PASSWORD_HASH, Set.of("ADMIN"), locked, totpOn);
	}

}
