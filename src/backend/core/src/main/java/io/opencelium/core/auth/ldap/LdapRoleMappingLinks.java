package io.opencelium.core.auth.ldap;

import java.util.Collection;

import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.user.RoleMappingLinks;
import io.opencelium.core.user.UserAccount;

/**
 * The answer of the LDAP login strategy to the user feature, whether the LDAP link of an OpenCelium user has role
 * mapping: the LDAP configuration of the directory ID of the link has the group search and a role map. It reads the
 * LDAP configurations at each question, so that a change of the setting applies at once. It has no answer for an OIDC
 * link.
 */
final class LdapRoleMappingLinks implements RoleMappingLinks {

	private final SettingReader settings;

	LdapRoleMappingLinks(SettingReader settings) {
		this.settings = settings;
	}

	@Override
	public boolean hasRoleMapping(UserAccount.LdapLink ldapLink, Collection<String> oidcIssuers) {
		return ldapLink != null && settings.items(LdapDirectories.KEY)
			.stream()
			.anyMatch(item -> ldapLink.directoryId().equals(item.get(LdapDirectories.ID))
					&& LdapDirectories.hasRoleMapping(item));
	}

}
