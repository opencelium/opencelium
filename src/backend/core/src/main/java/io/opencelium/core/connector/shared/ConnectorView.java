package io.opencelium.core.connector.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The read form of 1 connector.
 *
 * @param key                 the connector key
 * @param name                the connector name
 * @param description         the description, or {@code null}
 * @param invoker             the invoker key
 * @param timeoutSeconds      the time limit of 1 request to the external system
 * @param tlsCertificateCheck {@code false} when the connector does not check the TLS certificate of the external system
 * @param owner               the username of the owner
 * @param values              each stored value by item name, with {@code ****} for a protected item
 * @param missing             the name of each required item without a value
 * @param revision            the revision number
 */
public record ConnectorView(String key, String name, String description, String invoker, int timeoutSeconds,
		boolean tlsCertificateCheck, String owner, Map<String, String> values, List<String> missing, long revision) {

	public ConnectorView {
		values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
		missing = List.copyOf(missing);
	}

	/** Without the name, the description, the owner and the values: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "ConnectorView[key=" + key + ", invoker=" + invoker + ", revision=" + revision + "]";
	}

}
