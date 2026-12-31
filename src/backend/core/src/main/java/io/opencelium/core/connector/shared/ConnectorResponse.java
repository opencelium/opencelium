package io.opencelium.core.connector.shared;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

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
		@Schema(description = "The limits of the requests of the connector, or null for a connector without limits.")
		@Nullable LimitsForm limits,
		@Schema(description = "The username of the owner, or null when the owner does not exist any more.")
		String owner,
		@Schema(description = "The stored value of each public or protected item of the invoker, by item name. The"
				+ " value is **** for a protected item, and for an item whose value the secret storage holds. A"
				+ " reference to a global variable is there as it is, without the value of the global variable. For a"
				+ " protected item, this applies only to 1 reference without other text.")
		Map<String, String> values,
		@Schema(description = "The name of each required item of the invoker without a value; empty when each"
				+ " required item has a value.") List<String> missing,
		@Schema(description = "The accepted addresses of the connector: the scheme, the host and the port of the URL of"
				+ " each request of the invoker, as scheme://host:port with the port also when it is the default port,"
				+ " for example https://api.example.com:443. Each address is there 1 time, and it can come from the"
				+ " value of a global variable. The make sets them, and a"
				+ " change of the values with acceptAddresses true sets them again. A change of a global variable with"
				+ " acceptAddresses true replaces an address with its new one. At that time, a URL with a protected"
				+ " or private item in its scheme, host or port gives no address. A change of the invoker keeps them, so"
				+ " an address stays here when the invoker later marks its item as protected or private, or removes"
				+ " it.") List<String> addresses,
		@Schema(description = "The result of the last test of the connector: not-tested with null in each other"
				+ " field for a connector without a test result, and after a change of the values, of the proxy, of"
				+ " the time limit, of the TLS certificate check or of the invoker, and after a new value of a global"
				+ " variable that the connector uses. A change of the name, of the description or of the limits"
				+ " keeps the result.") TestResultResponse test,
		@Schema(description = "The connector session: the status active with expiresAt, the first end of a lifetime"
				+ " among the valid values of step items that core keeps for the connector, or the status none with"
				+ " null as expiresAt. A change of the values, of the proxy, of the time limit or of the TLS"
				+ " certificate check, a change of the invoker, and a new value of a global variable that the"
				+ " connector uses give the status none. A change of the name, of the description or of the limits"
				+ " keeps the connector session.") SessionResponse session) {

	public ConnectorResponse {
		missing = List.copyOf(missing);
		addresses = List.copyOf(addresses);
	}

	public static ConnectorResponse of(ConnectorView view) {
		return new ConnectorResponse(view.key(), view.name(), view.description(), view.invoker(),
				view.timeoutSeconds(), view.tlsCertificateCheck(), ProxyResponse.of(view.proxy()),
				LimitsForm.of(view.limits()), view.owner(), view.values(), view.missing(), view.addresses(),
				TestResultResponse.of(view.test()), SessionResponse.of(view.session()));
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
