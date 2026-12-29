package io.opencelium.core.connector.store;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import io.opencelium.core.connector.shared.ConnectorProxy;
import io.opencelium.core.connector.values.StoredValues;

/**
 * A connector as a test of it needs it: the data that the request of the test uses, and the revision number that the
 * stored result of the test must still find. The connector gives no secret ID. The values of the secret storage and the
 * proxy password are not in the record: {@link #secrets} and {@link #proxyPassword} read them, and the caller calls them
 * only when it needs them. The kept values of the connector session are not in it either: a test reads the stored
 * connector session when it needs the kept values, because another test can keep values while this test waits.
 *
 * @param secrets             reads and decrypts each value that the secret storage holds, by item name, at each call
 * @param proxyPassword       reads and decrypts the proxy password at each call and gives it as UTF-8 bytes, which
 *                            the caller zeroes after use; gives {@code null} when the proxy has no proxy password
 */
public record ConnectorForTest(String key, String invoker, int timeoutSeconds, boolean tlsCertificateCheck,
		StoredValues values, Set<String> addresses, long revision, Supplier<Map<String, String>> secrets,
		ConnectorProxy proxy, Supplier<byte[]> proxyPassword) {

	public ConnectorForTest {
		// Not Set.copyOf: an OpenCelium user can choose many hosts with 1 hash code, and only a HashSet stays fast then.
		addresses = Collections.unmodifiableSet(new HashSet<>(addresses));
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
