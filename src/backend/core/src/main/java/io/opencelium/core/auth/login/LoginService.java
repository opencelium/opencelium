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
		// Only after the correct password: a wrong password must get the same answer with TOTP on and off.
		if (user.totpOn()) {
			return new LoginResult.TotpRequired(totpChallenges.issue(user.tenantId().value(), user.userId()));
		}
		return new LoginResult.SessionStarted(sessions.start(user.authenticated()));
	}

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
