package io.opencelium.core.auth.oidc;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.core.settings.SettingRule;

final class OidcProvidersDiscoveryRule implements SettingRule {

	static final String NO_DISCOVERY_DOCUMENT = "no-discovery-document";

	private static final Log log = LogFactory.getLog(OidcProvidersDiscoveryRule.class);

	private final OidcProviders forms;

	private final OidcDiscovery discovery;

	OidcProvidersDiscoveryRule(OidcProviders forms, OidcDiscovery discovery) {
		this.forms = forms;
		this.discovery = discovery;
	}

	@Override
	public boolean validate(Object value) {
		return forms.validate(value);
	}

	@Override
	public Optional<String> problemOf(Object value, Object stored) {
		Optional<String> invalid = SettingRule.super.problemOf(value, stored);
		if (invalid.isPresent()) {
			return invalid;
		}
		Map<String, String> storedIssuerUrls = issuerUrlsOf(stored);
		for (Object provider : (List<?>) value) {
			Map<?, ?> fields = (Map<?, ?>) provider;
			String id = (String) fields.get(OidcProviders.ID);
			String issuerUrl = (String) fields.get(OidcProviders.ISSUER_URL);
			// A change of another field, for example the display name, needs no IdP that answers.
			if (!issuerUrl.equals(storedIssuerUrls.get(id))) {
				try {
					// Not through the cache, which can still keep the failure of an IdP that is back.
					discovery.discover(id, issuerUrl);
				}
				catch (NoDiscoveryDocumentException ex) {
					log.info("The change of the OIDC providers is refused: " + ex.getMessage());
					return Optional.of(NO_DISCOVERY_DOCUMENT);
				}
			}
		}
		return Optional.empty();
	}

	private static Map<String, String> issuerUrlsOf(Object stored) {
		Map<String, String> issuerUrls = new HashMap<>();
		if (stored instanceof List<?> items) {
			for (Object item : items) {
				if (item instanceof Map<?, ?> fields && fields.get(OidcProviders.ID) instanceof String id
						&& fields.get(OidcProviders.ISSUER_URL) instanceof String issuerUrl) {
					issuerUrls.put(id, issuerUrl);
				}
			}
		}
		return issuerUrls;
	}

}
