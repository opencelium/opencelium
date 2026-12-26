package io.opencelium.core.auth.login;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.ProviderNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;

import io.opencelium.core.auth.ldap.LdapBusyException;
import io.opencelium.core.auth.ldap.LdapEmailTakenException;
import io.opencelium.core.auth.ldap.LdapUnavailableException;
import io.opencelium.core.auth.ldap.LdapUsernameTakenException;
import io.opencelium.core.auth.login.LoginResult.Refusal;
import io.opencelium.core.auth.session.SessionService;
import io.opencelium.core.auth.totp.TotpChallenges;

/**
 * The login of an OpenCelium user with a name and a password; the name is a username or an email. The login strategies
 * of the deployment mode compare them. A correct pair starts a session. For a user with TOTP on it starts none: the
 * login gives a TOTP challenge, and the end of the login with a code starts the session. The login examines the TOTP
 * state of the user only after the password was correct, so that a wrong password gets the same result with TOTP on
 * and off.
 * <p>
 * A login that cannot read the user is not refused: it stops with an error, so that the person does not read "wrong
 * password" and the operator sees the problem.
 */
@Service
final class LoginService {

	private final AuthenticationManager loginStrategies;

	private final SessionService sessions;

	private final TotpChallenges totpChallenges;

	LoginService(LoginStrategies loginStrategies, SessionService sessions, TotpChallenges totpChallenges) {
		this.loginStrategies = loginStrategies.authenticationManager();
		this.sessions = sessions;
		this.totpChallenges = totpChallenges;
	}

	/**
	 * @param name     a username or an email of a user of the current tenant
	 * @param password the password of the user
	 * @throws IllegalStateException when the login strategy cannot read the user, for example because the database
	 *                               does not answer
	 */
	LoginResult login(String name, String password) {
		Authentication login;
		try {
			login = loginStrategies.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(name, password));
		}
		catch (InternalAuthenticationServiceException ex) {
			// The cause of the wrapper, not the wrapper: Spring Security answers each AuthenticationException in the
			// cause chain with the status code 401 again.
			throw new IllegalStateException("A login stopped: the OpenCelium user of the name cannot be read.",
					ex.getCause());
		}
		catch (AuthenticationException refusal) {
			return new LoginResult.Refused(refusalOf(refusal));
		}
		LoginUser user = (LoginUser) login.getPrincipal();
		if (user.totpOn()) {
			return new LoginResult.TotpRequired(totpChallenges.issue(user.tenantId().value(), user.userId()));
		}
		return new LoginResult.SessionStarted(sessions.start(user.authenticated()));
	}

	/**
	 * The refusal for each type of error of a login strategy, and never the message of the error: a login strategy can
	 * put the name into its message. The password provider and the LDAP login strategy give 1 type for a wrong name
	 * and for a wrong password.
	 */
	private static Refusal refusalOf(AuthenticationException refusal) {
		return switch (refusal) {
			case LockedException _ -> Refusal.USER_LOCKED;
			case BadCredentialsException _ -> Refusal.WRONG_NAME_OR_PASSWORD;
			case ProviderNotFoundException _ -> Refusal.NO_LOGIN_STRATEGY;
			case LdapUnavailableException _ -> Refusal.LDAP_UNAVAILABLE;
			case LdapBusyException _ -> Refusal.LDAP_BUSY;
			case LdapUsernameTakenException _ -> Refusal.USERNAME_TAKEN;
			case LdapEmailTakenException _ -> Refusal.EMAIL_TAKEN;
			default -> Refusal.OTHER;
		};
	}

}
