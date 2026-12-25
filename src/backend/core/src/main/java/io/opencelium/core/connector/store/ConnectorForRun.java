package io.opencelium.core.connector.store;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.connector.shared.ConnectorProxy;
import io.opencelium.core.connector.values.StoredValues;

/**
 * A connector as a run needs it. It holds no value of the secret storage, only the secret references.
 *
 * @param key                 the connector key
 * @param timeoutSeconds      the time limit of 1 request to the external system
 * @param tlsCertificateCheck {@code false} when the connector does not check the TLS certificate of the external system
 * @param values              the stored text of each public value, and the name of each item whose value is in the
 *                            secret storage
 * @param addresses           the accepted addresses of the connector, each as {@code scheme://host:port}
 * @param proxy               the stored proxy of the connector, without its proxy password
 * @param secrets             the secret reference of each value in the secret storage, by item name
 * @param proxyPassword       the secret reference of the stored proxy password; {@code null} for none
 */
public record ConnectorForRun(String key, int timeoutSeconds, boolean tlsCertificateCheck, StoredValues values,
		List<String> addresses, ConnectorProxy proxy, Map<String, SecretReference> secrets,
		SecretReference proxyPassword) {

	/** The copy is a {@link HashMap}, because a person can choose many item names with 1 hash code. */
	public ConnectorForRun {
		secrets = Collections.unmodifiableMap(new HashMap<>(secrets));
	}

	/** Without the values, the addresses and the proxy: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "ConnectorForRun[key=" + key + "]";
	}

}
