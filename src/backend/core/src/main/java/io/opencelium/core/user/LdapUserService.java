package io.opencelium.core.user;

import java.time.Clock;

import org.springframework.stereotype.Service;

import io.opencelium.core.tenant.CurrentTenant;

/** Finds or creates the user of an LDAP login in the current tenant. */
@Service
public class LdapUserService {

	private final UserRepository users;

	private final CurrentTenant currentTenant;

	private final Clock clock;

	LdapUserService(UserRepository users, CurrentTenant currentTenant, Clock clock) {
		this.users = users;
		this.currentTenant = currentTenant;
		this.clock = clock;
	}

	/**
	 * The OpenCelium user of the LDAP account of a correct LDAP login, in the current tenant: the user with the LDAP
	 * link of the DN, else a new user with that LDAP link.
	 *
	 * @param identity the LDAP account of the login
	 * @return the OpenCelium user, as the login starts its session
	 */
	public LdapUser findOrCreateByLdapLink(LdapIdentity identity) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
