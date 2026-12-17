package io.opencelium.core.connector.shared;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The form of the field {@code proxy} of the body of a make and of a change of the values in the OpenAPI document. The
 * endpoints read the field as part of their body, and {@link ConnectorProxyRules} examines it. The text of the value
 * shows only the mode, because the proxy password is a secret.
 *
 * @param mode     the mode
 * @param url      the proxy URL
 * @param username the proxy username
 * @param password the proxy password
 */
@Schema(name = "ConnectorProxyChange", description = "The proxy of a connector in the body of a make or of a change of"
		+ " the values. A change gives the full proxy. The body has no other field.")
public record ProxyForm(
		@Schema(description = "The mode: inherit (the global proxy of the tenant), own (the proxy of the connector) or"
				+ " none (no proxy).", requiredMode = Schema.RequiredMode.REQUIRED,
				allowableValues = { "inherit", "own", "none" }) String mode,
		@Schema(description = "The proxy URL, only for the mode own, where it is necessary: 255 characters or less, the"
				+ " scheme http, a host name or an IP address, and a port that can be left out for the port 80, for"
				+ " example http://proxy.acme.com:3128. A URL with a username, a path, a query or a fragment is not"
				+ " valid.") String url,
		@Schema(description = "The proxy username, only for the mode own: 1 to 255 characters without a control"
				+ " character.") String username,
		@Schema(description = "The proxy password, only for the mode own and with a proxy username: 1 to 255"
				+ " characters, not ****. Core keeps it in the secret storage. A change without it keeps the kept"
				+ " proxy password when the proxy URL is the same, and the proxy username is there. With a new proxy"
				+ " URL and a proxy username, a change must give it again, also from the owner. A change to inherit or"
				+ " none, and a proxy without a proxy username, delete it.") String password) {

	@Override
	public String toString() {
		return "ProxyForm[mode=" + mode + "]";
	}

}
