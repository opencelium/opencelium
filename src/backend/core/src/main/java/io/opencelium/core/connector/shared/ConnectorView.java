package io.opencelium.core.connector.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.connector.ConnectorLimits;

public record ConnectorView(String key, String name, String description, String invoker, int timeoutSeconds,
		boolean tlsCertificateCheck, ConnectorProxy proxy, @Nullable ConnectorLimits limits, String owner,
		Map<String, String> values, List<String> missing, List<String> addresses, TestResult test, SessionState session,
		long revision) {

	public ConnectorView {
		Objects.requireNonNull(proxy, "proxy");
		Objects.requireNonNull(session, "session");
		values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
		missing = List.copyOf(missing);
		addresses = List.copyOf(addresses);
	}

	/** Without the name, the description, the owner, the values and the addresses: a log line can show this text. */
	@Override
	public String toString() {
		return "ConnectorView[key=" + key + ", invoker=" + invoker + ", revision=" + revision + "]";
	}

}
