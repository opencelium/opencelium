package io.opencelium.core.auth.oidc;

import java.time.Clock;

/** Keeps the login records of the started OIDC logins. */
class OidcStartedLogins {

	private static final int MAX_LOGINS = 100_000;

	private final OidcLoginRepository logins;

	OidcStartedLogins(OidcLoginRepository logins, Clock clock) {
		this(logins, clock, MAX_LOGINS);
	}

	OidcStartedLogins(OidcLoginRepository logins, Clock clock, int maxLogins) {
		this.logins = logins;
	}

	void keep(OidcLoginRecord login) {
		logins.insert(login);
	}

}
