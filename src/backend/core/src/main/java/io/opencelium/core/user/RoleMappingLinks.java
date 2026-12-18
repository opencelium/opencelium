package io.opencelium.core.user;

import java.util.Collection;

/**
 * Tells whether the link of an OpenCelium user to an LDAP directory or to an IdP has role mapping: the setting of that
 * LDAP configuration or of that OIDC provider has a role map, and the login sets the roles of the OpenCelium user from
 * the groups of the person. The user feature asks it when an admin changes the roles of an OpenCelium user, because an
 * admin cannot change roles that the next login sets again. The authentication implements it from the settings of the
 * LDAP configurations and of the OIDC providers, because only it knows their form; each implementation answers for the
 * links of its own kind and says {@code false} for the other kind. The user feature asks all implementations, and a link
 * has role mapping when 1 of them says {@code true}. The cloud mode has no LDAP configuration and no OIDC provider in
 * its settings, so there no link has role mapping.
 */
public interface RoleMappingLinks {

	/**
	 * @param ldapLink    the LDAP link of the OpenCelium user, or {@code null} when it has none
	 * @param oidcIssuers the issuer URL of each OIDC link of the OpenCelium user; empty when it has none
	 * @return {@code true} when this implementation has a link in the arguments of its kind whose LDAP configuration or
	 *         OIDC provider has role mapping now
	 */
	boolean hasRoleMapping(UserAccount.LdapLink ldapLink, Collection<String> oidcIssuers);

}
