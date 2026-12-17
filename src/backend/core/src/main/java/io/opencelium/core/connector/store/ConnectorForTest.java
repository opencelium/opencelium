package io.opencelium.core.connector.store;

import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import io.opencelium.core.connector.shared.ConnectorProxy;
import io.opencelium.core.connector.values.StoredValues;

/**
 * A connector as a test of it needs it: the data that the request of the test uses, and the revision number that the
 * stored result of the test must still find. The connector gives no secret ID. The values of the secret storage, the
 * proxy password and the kept values of the connector session are not in the record: {@link #secrets},
 * {@link #proxyPassword} and the reader of {@link #session} read them, and the caller calls them only when it needs
 * them.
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
 * @param proxy               the stored proxy of the connector: its mode and, for the mode {@code own}, its proxy URL
 *                            and its proxy username
 * @param proxyPassword       reads and decrypts the proxy password at each call and gives it as UTF-8 bytes, which
 *                            the caller zeroes after use; gives {@code null} when the proxy has no proxy password
 * @param session             the connector session of the connector, with its reader of the kept values
 */
public record ConnectorForTest(String key, String invoker, int timeoutSeconds, boolean tlsCertificateCheck,
		StoredValues values, Set<String> addresses, long revision, Supplier<Map<String, String>> secrets,
		ConnectorProxy proxy, Supplier<byte[]> proxyPassword, KeptSession session) {

	public ConnectorForTest {
		addresses = Set.copyOf(addresses);
	}

	/**
	 * Without the values, the addresses and the proxy: they are the credentials and the addresses of an external
	 * system and of the network of the owner, and a log line can show the text of a record.
	 */
	@Override
	public String toString() {
		return "ConnectorForTest[key=" + key + ", invoker=" + invoker + ", revision=" + revision + "]";
	}

}
