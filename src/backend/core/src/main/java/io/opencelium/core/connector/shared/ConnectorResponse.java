package io.opencelium.core.connector.shared;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The JSON form of the read form of 1 connector, as the body of a response. Each field is in the body, also a field
 * without a value: {@code description} is {@code null} then, and {@code missing} is an empty array. The revision number
 * is not in the body: the header {@code ETag} gives it.
 *
 * @param key                 the connector key
 * @param name                the connector name
 * @param description         the description, or {@code null}
 * @param invoker             the invoker key
 * @param timeoutSeconds      the time limit of 1 request to the external system, in seconds
 * @param tlsCertificateCheck {@code false} when the connector does not check the TLS certificate
 * @param owner               the username of the owner
 * @param values              each stored value by item name, with {@code ****} for a protected item
 * @param missing             the name of each required item without a value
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
		@Schema(description = "The username of the owner.") String owner,
		@Schema(description = "The stored value of each public or protected item of the invoker, by item name. The"
				+ " value of a protected item is ****.") Map<String, String> values,
		@Schema(description = "The name of each required item of the invoker without a value; empty when each"
				+ " required item has a value.") List<String> missing) {

	public static ConnectorResponse of(ConnectorView view) {
		return new ConnectorResponse(view.key(), view.name(), view.description(), view.invoker(),
				view.timeoutSeconds(), view.tlsCertificateCheck(), view.owner(), view.values(), view.missing());
	}

	/** Without the name, the description, the owner and the values: Spring writes the body of a response to the log. */
	@Override
	public String toString() {
		return "ConnectorResponse[key=" + key + ", invoker=" + invoker + "]";
	}

}
