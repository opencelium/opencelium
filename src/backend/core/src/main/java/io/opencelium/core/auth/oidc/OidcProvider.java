package io.opencelium.core.auth.oidc;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.auth.rolemap.RoleMap;

/**
 * An OIDC provider of the setting, with the values that the endpoints of a login use.
 *
 * @param issuerUrl    the issuer URL of the IdP
 * @param clientId     the client ID of core at the IdP
 * @param clientSecret the reference of the client secret in the secret storage, never the client secret; {@code null}
 *                     when the item has none
 * @param emailLink    the email-link option: an ID token with a verified email may log in as the OpenCelium user with
 *                     that email; {@code false} when the item does not give the option
 * @param groupClaim   the name of the claim of the ID token that holds the groups of the person; {@code null} when the
 *                     item has no role mapping
 * @param roleMap      the role map of the item; without items when the item has no role mapping
 */
record OidcProvider(String issuerUrl, String clientId, SecretReference clientSecret, boolean emailLink,
		String groupClaim, RoleMap roleMap) {

	/**
	 * @return {@code true} when the roles of a login come from the groups of the ID token: the item has role mapping, as
	 *         {@link OidcProviders#hasRoleMapping(Map)} says
	 */
	boolean hasRoleMapping() {
		return groupClaim != null;
	}

	/**
	 * @param items      the items of the setting of the OIDC providers
	 * @param providerId the provider ID of the item
	 * @return the OIDC provider of the item with the provider ID; an item without text for the issuer URL and the client
	 *         ID has no use
	 */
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
