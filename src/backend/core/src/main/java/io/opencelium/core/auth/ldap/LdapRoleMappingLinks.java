package io.opencelium.core.auth.ldap;

import java.util.Collection;

import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.user.RoleMappingLinks;
import io.opencelium.core.user.UserAccount;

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
