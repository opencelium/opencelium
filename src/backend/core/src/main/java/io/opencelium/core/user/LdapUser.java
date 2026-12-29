package io.opencelium.core.user;

import java.util.Set;

import io.opencelium.common.tenant.TenantId;

public record LdapUser(String id, TenantId tenantId, String username, Set<String> roles) {

	public LdapUser {
		roles = Set.copyOf(roles);
	}

}
