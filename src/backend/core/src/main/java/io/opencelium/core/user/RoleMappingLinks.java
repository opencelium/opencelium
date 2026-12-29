package io.opencelium.core.user;

import java.util.Collection;

public interface RoleMappingLinks {

	/**
	 * Each implementation gets the links of both kinds and must answer {@code false} for the other kind.
	 * {@code ldapLink} is {@code null} for a user without one.
	 */
	boolean hasRoleMapping(UserAccount.LdapLink ldapLink, Collection<String> oidcIssuers);

}
