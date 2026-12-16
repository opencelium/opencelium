package io.opencelium.core.connector.store;

import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import io.opencelium.core.connector.values.StoredValues;

/**
 * A connector as a test of it needs it: the data that the request of the test uses, and the revision number that the
 * stored result of the test must still find. The connector gives no secret ID. The values of the secret storage are
 * not in the record: {@link #secrets} reads them, and the caller calls it only when it needs them.
 *
 * @param key                 the connector key
 * @param invoker             the invoker key
 * @param timeoutSeconds      the time limit of 1 request to the external system
 * @param tlsCertificateCheck {@code false} when the connector does not check the TLS certificate of the external system
 * @param values              the stored text of each public value, and the name of each item whose value is in the
 *                            secret storage
 * @param addresses           the accepted addresses of the connector, each as {@code scheme://host:port}
 * @param revision            the revision number of the connector when the test read it
 * @param secrets             reads and decrypts each value that the secret storage holds, by item name, at each call
 */
public record ConnectorForTest(String key, String invoker, int timeoutSeconds, boolean tlsCertificateCheck,
		StoredValues values, Set<String> addresses, long revision, Supplier<Map<String, String>> secrets) {

	public ConnectorForTest {
		addresses = Set.copyOf(addresses);
	}

	/**
	 * Without the values and the addresses: they are the credentials and the addresses of an external system, and a log
	 * line can show the text of a record.
	 */
	@Override
	public String toString() {
		return "ConnectorForTest[key=" + key + ", invoker=" + invoker + ", revision=" + revision + "]";
	}

}
