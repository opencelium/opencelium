package io.opencelium.core.connector.store;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import io.opencelium.core.connector.shared.ConnectorProxy;
import io.opencelium.core.connector.values.StoredValues;

/**
 * The 2 suppliers decrypt at each call: call them only after the address of the request is accepted.
 * {@code proxyPassword} gives {@code null} without a proxy password, and the caller zeroes its bytes.
 */
public record ConnectorForTest(String key, String owner, String invoker, int timeoutSeconds,
		boolean tlsCertificateCheck, StoredValues values, Set<String> globalVariables, Set<String> addresses,
		long revision, Supplier<Map<String, String>> secrets, ConnectorProxy proxy, Supplier<byte[]> proxyPassword) {

	public ConnectorForTest {
		globalVariables = Set.copyOf(globalVariables);
		// Not Set.copyOf: it is very slow with many hosts of 1 hash code, which an OpenCelium user can choose.
		addresses = Collections.unmodifiableSet(new HashSet<>(addresses));
	}

	/** Without the values, the addresses and the proxy: a log line can show this text. */
	@Override
	public String toString() {
		return "ConnectorForTest[key=" + key + ", invoker=" + invoker + ", revision=" + revision + "]";
	}

}
