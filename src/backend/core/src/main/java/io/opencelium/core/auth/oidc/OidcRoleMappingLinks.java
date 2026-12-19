package io.opencelium.core.auth.oidc;

import java.util.Collection;

import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.user.RoleMappingLinks;
import io.opencelium.core.user.UserAccount;

/**
 * The answer of the OIDC login strategy to the user feature, whether an OIDC link of an OpenCelium user has role
 * mapping: an OIDC provider with the issuer URL of the link has the group claim and a role map. The issuer of an OIDC
 * link is the issuer URL of its OIDC provider. It reads the OIDC providers at each question, so that a change of the
 * setting applies at once. It has no answer for an LDAP link.
 */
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
