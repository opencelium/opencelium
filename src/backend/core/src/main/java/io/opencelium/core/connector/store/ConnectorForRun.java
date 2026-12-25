package io.opencelium.core.connector.store;

import java.util.List;

import io.opencelium.core.connector.shared.ConnectorProxy;
import io.opencelium.core.connector.values.StoredValues;

/**
 * A connector as a run needs it. It holds no value of the secret storage and no secret ID.
 *
 * @param key                 the connector key
 * @param timeoutSeconds      the time limit of 1 request to the external system
 * @param tlsCertificateCheck {@code false} when the connector does not check the TLS certificate of the external system
 * @param values              the stored text of each public value, and the name of each item whose value is in the
 *                            secret storage
 * @param addresses           the accepted addresses of the connector, each as {@code scheme://host:port}
 * @param proxy               the stored proxy of the connector, without its proxy password
 */
public record ConnectorForRun(String key, int timeoutSeconds, boolean tlsCertificateCheck, StoredValues values,
		List<String> addresses, ConnectorProxy proxy) {

	/** Without the values, the addresses and the proxy: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "ConnectorForRun[key=" + key + "]";
	}

}
