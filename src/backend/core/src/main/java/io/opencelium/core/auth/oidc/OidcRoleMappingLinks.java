package io.opencelium.core.auth.oidc;

import java.util.Collection;

import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.user.RoleMappingLinks;
import io.opencelium.core.user.UserAccount;

final class OidcRoleMappingLinks implements RoleMappingLinks {

	private final SettingReader settings;

	OidcRoleMappingLinks(SettingReader settings) {
		this.settings = settings;
	}

	@Override
	public boolean hasRoleMapping(UserAccount.LdapLink ldapLink, Collection<String> oidcIssuers) {
		return !oidcIssuers.isEmpty() && settings.items(OidcProviders.KEY)
			.stream()
			.anyMatch(item -> oidcIssuers.contains(item.get(OidcProviders.ISSUER_URL))
					&& OidcProviders.hasRoleMapping(item));
	}

}
