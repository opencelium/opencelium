package io.opencelium.core.auth.oidc;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import io.opencelium.core.auth.rolemap.RoleMap;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.settings.SettingList;
import io.opencelium.core.settings.SettingList.ItemField;
import io.opencelium.core.settings.SettingRule;
import io.opencelium.core.settings.SettingType;

final class OidcProviders implements SettingRule {

	static final String KEY = "oidc.providers";

	static final String ID = "id";

	static final String DISPLAY_NAME = "display-name";

	static final String ISSUER_URL = "issuer-url";

	static final String CLIENT_ID = "client-id";

	static final String CLIENT_SECRET = "client-secret";

	static final String EMAIL_LINK = "email-link";

	static final String GROUP_CLAIM = "group-claim";

	static final SettingList ITEMS = new SettingList(List.of(
			new ItemField(ID, SettingType.TEXT, null, 1, 40).withExample("keycloak"),
			new ItemField(DISPLAY_NAME, SettingType.TEXT, null, 1, 100).withExample("Keycloak"),
			new ItemField(ISSUER_URL, SettingType.TEXT, null, 1, 2048)
				.withExample("https://login.example.com/realms/main"),
			new ItemField(CLIENT_ID, SettingType.TEXT, null, 1, 255).withExample("opencelium"),
			new ItemField(CLIENT_SECRET, SettingType.SECRET, null, 1, 1024),
			new ItemField(EMAIL_LINK, SettingType.BOOLEAN, false, 0, 0).withExample(false),
			ItemField.optional(GROUP_CLAIM, SettingType.TEXT, 1, 255).withExample("groups"),
			RoleMap.field("opencelium-admins")), ID, CLIENT_SECRET, ISSUER_URL);

	private static final Pattern PROVIDER_ID = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])?");

	private static final String HTTPS = "https";

	private final DeploymentMode mode;

	OidcProviders(DeploymentMode mode) {
		this.mode = mode;
	}

	@Override
	public boolean validate(Object value) {
		if (!(value instanceof List<?> providers)) {
			return false;
		}
		if (providers.isEmpty()) {
			return true;
		}
		if (mode != DeploymentMode.SELF_HOST) {
			return false;
		}
		return providers.stream().allMatch(provider -> provider instanceof Map<?, ?> fields && isValid(fields));
	}

	private static boolean isValid(Map<?, ?> provider) {
		return provider.get(ID) instanceof String id && isProviderId(id)
				&& provider.get(ISSUER_URL) instanceof String issuerUrl && isHttpsUrlWithHost(issuerUrl)
				&& hasValidRoleMapping(provider);
	}

	private static boolean hasValidRoleMapping(Map<?, ?> provider) {
		Object groupClaim = provider.get(GROUP_CLAIM);
		Object roleMap = provider.get(RoleMap.FIELD);
		if (groupClaim == null && roleMap == null) {
			return true;
		}
		return groupClaim instanceof String && RoleMap.isValid(roleMap, group -> true);
	}

	static boolean hasRoleMapping(Map<String, Object> item) {
		return item.get(GROUP_CLAIM) instanceof String && !RoleMap.of(item.get(RoleMap.FIELD)).items().isEmpty();
	}

	/** The login endpoints get the ID from the path of the request: only after this check may a log line name it. */
	static boolean isProviderId(String text) {
		return PROVIDER_ID.matcher(text).matches();
	}

	private static boolean isHttpsUrlWithHost(String text) {
		try {
			URI url = new URI(text);
			return HTTPS.equalsIgnoreCase(url.getScheme()) && url.getHost() != null;
		}
		catch (URISyntaxException ex) {
			return false;
		}
	}

}
