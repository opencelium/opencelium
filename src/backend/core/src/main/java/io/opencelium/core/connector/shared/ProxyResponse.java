package io.opencelium.core.connector.shared;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.connector.values.ConnectorValues;

/**
 * The JSON form of the proxy of a connector in the read form: the mode, and for the mode {@code own} the proxy URL, the
 * proxy username when there is one, and {@code ****} in place of a kept proxy password. A field without a value is not
 * in the body.
 *
 * @param mode     the mode: {@code inherit}, {@code own} or {@code none}
 * @param url      the proxy URL of the mode {@code own}
 * @param username the proxy username, when the proxy has one
 * @param password {@code ****} when the secret storage keeps a proxy password
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(name = "ConnectorProxy", description = "The proxy of a connector in the read form. A field without a value is"
		+ " not in the body.")
public record ProxyResponse(
		@Schema(description = "The mode: inherit (the global proxy of the tenant), own (the proxy of the connector) or"
				+ " none (no proxy).") String mode,
		@Schema(description = "The proxy URL of the mode own.") String url,
		@Schema(description = "The proxy username of the mode own; not in the body when the proxy has none.")
		String username,
		@Schema(description = "**** when the secret storage keeps a proxy password for the connector; never the proxy"
				+ " password itself.") String password) {

	public static ProxyResponse of(ConnectorProxy proxy) {
		return new ProxyResponse(proxy.mode().text(), proxy.url(), proxy.username(),
				proxy.passwordKept() ? ConnectorValues.MASK : null);
	}

	/** Without the proxy URL and the proxy username: Spring writes the body of a response to the log. */
	@Override
	public String toString() {
		return "ProxyResponse[mode=" + mode + "]";
	}

}
