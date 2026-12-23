package io.opencelium.core.connector.shared;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The JSON form of the read form of 1 connector, as the body of a response. Each field is in the body, also a field
 * without a value: {@code description} is {@code null} then, and {@code missing} and {@code addresses} are an empty
 * array. The revision number is not in the body: the header {@code ETag} gives it.
 *
 * @param key                 the connector key
 * @param name                the connector name
 * @param description         the description, or {@code null}
 * @param invoker             the invoker key
 * @param timeoutSeconds      the time limit of 1 request to the external system, in seconds
 * @param tlsCertificateCheck {@code false} when the connector does not check the TLS certificate
 * @param proxy               the proxy of the connector, with {@code ****} in place of a kept proxy password
 * @param owner               the username of the owner, or {@code null} when the owner does not exist any more
 * @param values              each stored value by item name, with {@code ****} for a protected item
 * @param missing             the name of each required item without a value
 * @param addresses           the accepted addresses of the connector, each as {@code scheme://host:port}
 * @param test                the result of the last test of the connector
 * @param session             the connector session of the connector
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "Connector", description = "The read form of a connector. Each field is in the body, also a field"
		+ " with null.")
public record ConnectorResponse(@Schema(description = "The connector key.") String key,
		@Schema(description = "The connector name.") String name,
		@Schema(description = "The description of the connector, or null.") String description,
		@Schema(description = "The invoker key.") String invoker,
		@Schema(description = "The time limit of 1 request to the external system, in seconds.") int timeoutSeconds,
		@Schema(description = "False when the connector does not check the TLS certificate of the external system.")
		boolean tlsCertificateCheck,
		@Schema(description = "The proxy of the connector: the mode, and for the mode own the proxy URL, the proxy"
				+ " username and **** in place of a kept proxy password. A connector without a proxy of its own has"
				+ " the mode inherit.") ProxyResponse proxy,
		@Schema(description = "The username of the owner, or null when the owner does not exist any more.")
		String owner,
		@Schema(description = "The stored value of each public or protected item of the invoker, by item name. The"
				+ " value of a protected item is ****.") Map<String, String> values,
		@Schema(description = "The name of each required item of the invoker without a value; empty when each"
				+ " required item has a value.") List<String> missing,
		@Schema(description = "The accepted addresses of the connector: the scheme, the host and the port of the URL of"
				+ " each request of the invoker, as scheme://host:port with the port also when it is the default port,"
				+ " for example https://api.example.com:443. Each address is there 1 time. The make sets them, and a"
				+ " change of the values with acceptAddresses true sets them again. At that time, a URL with a protected"
				+ " or private item in its scheme, host or port gives no address. A change of the invoker keeps them, so"
				+ " an address stays here when the invoker later marks its item as protected or private, or removes"
				+ " it.") List<String> addresses,
		@Schema(description = "The result of the last test of the connector: not-tested with null in the other 3"
				+ " fields for a connector without a test result, and after a change of the values, of the proxy, of"
				+ " the time limit, of the TLS certificate check or of the invoker. A change of the name or of the"
				+ " description keeps the result.") TestResultResponse test,
		@Schema(description = "The connector session: the status active with expiresAt, the first end of a lifetime"
				+ " among the valid values of step items that core keeps for the connector, or the status none with"
				+ " null as expiresAt. A change of the values, of the proxy, of the time limit or of the TLS"
				+ " certificate check, and a change of the invoker, give the status none. A change of the name or of"
				+ " the description keeps the connector session.") SessionResponse session) {

	public ConnectorResponse {
		missing = List.copyOf(missing);
		addresses = List.copyOf(addresses);
	}

	public static ConnectorResponse of(ConnectorView view) {
		return new ConnectorResponse(view.key(), view.name(), view.description(), view.invoker(),
				view.timeoutSeconds(), view.tlsCertificateCheck(), ProxyResponse.of(view.proxy()), view.owner(),
				view.values(), view.missing(), view.addresses(), TestResultResponse.of(view.test()),
				SessionResponse.of(view.session()));
	}

	/**
	 * Without the name, the description, the owner, the values and the addresses: Spring writes the body of a response
	 * to the log.
	 */
	@Override
	public String toString() {
		return "ConnectorResponse[key=" + key + ", invoker=" + invoker + "]";
	}

}
