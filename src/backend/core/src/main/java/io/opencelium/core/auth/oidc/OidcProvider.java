package io.opencelium.core.auth.oidc;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.auth.rolemap.RoleMap;

record OidcProvider(String issuerUrl, String clientId, SecretReference clientSecret, boolean emailLink,
		String groupClaim, RoleMap roleMap) {

	boolean hasRoleMapping() {
		return groupClaim != null;
	}

	static Optional<OidcProvider> find(List<Map<String, Object>> items, String providerId) {
		for (Map<String, Object> item : items) {
			if (providerId.equals(item.get(OidcProviders.ID)) && item.get(OidcProviders.ISSUER_URL) instanceof String
					issuerUrl && item.get(OidcProviders.CLIENT_ID) instanceof String clientId) {
				SecretReference clientSecret = item.get(OidcProviders.CLIENT_SECRET) instanceof SecretReference reference
						? reference : null;
				boolean emailLink = item.get(OidcProviders.EMAIL_LINK) instanceof Boolean enabled && enabled;
				boolean roleMapping = OidcProviders.hasRoleMapping(item);
				String groupClaim = roleMapping ? (String) item.get(OidcProviders.GROUP_CLAIM) : null;
				RoleMap roleMap = roleMapping ? RoleMap.of(item.get(RoleMap.FIELD)) : new RoleMap(List.of());
				return Optional.of(new OidcProvider(issuerUrl, clientId, clientSecret, emailLink, groupClaim, roleMap));
			}
		}
		return Optional.empty();
	}

}
