package io.opencelium.core.user;

import java.util.Set;

import io.opencelium.common.tenant.TenantId;

/**
 * The LDAP OpenCelium user of a correct LDAP login, as the login starts its session. The record keeps its own copy of
 * the roles, so that a later change of the set of the caller does not change the roles of the session.
 *
 * @param id       the ID of the OpenCelium user
 * @param tenantId the tenant of the OpenCelium user
 * @param username the username of the OpenCelium user
 * @param roles    the roles of the OpenCelium user
 */
public record LdapUser(String id, TenantId tenantId, String username, Set<String> roles) {

	public LdapUser {
		roles = Set.copyOf(roles);
	}

}
