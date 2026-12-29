package io.opencelium.core.connector.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The read form of 1 connector.
 *
 * @param description         the description, or {@code null}
 * @param owner               the username of the owner, or {@code null} when the owner does not exist any more
 * @param missing             the name of each required item without a value
 * @param session             the connector session: the valid values of step items that the connector keeps, while its
 *                            invoker is as it was when they were kept; {@link SessionState#NONE} for a connector
 *                            without a valid kept value and after a change that resets the test result
 */
public record ConnectorView(String key, String name, String description, String invoker, int timeoutSeconds,
		boolean tlsCertificateCheck, ConnectorProxy proxy, String owner, Map<String, String> values,
		List<String> missing, List<String> addresses, TestResult test, SessionState session, long revision) {

	public ConnectorView {
		Objects.requireNonNull(proxy, "proxy");
		Objects.requireNonNull(session, "session");
		values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
		missing = List.copyOf(missing);
		addresses = List.copyOf(addresses);
	}

	/** A connector without a valid kept value: the connector session is {@link SessionState#NONE}. */
	public ConnectorView(String key, String name, String description, String invoker, int timeoutSeconds,
			boolean tlsCertificateCheck, ConnectorProxy proxy, String owner, Map<String, String> values,
			List<String> missing, List<String> addresses, TestResult test, long revision) {
		this(key, name, description, invoker, timeoutSeconds, tlsCertificateCheck, proxy, owner, values, missing,
				addresses, test, SessionState.NONE, revision);
	}

	/**
	 * Without the name, the description, the owner, the values and the addresses: a log line can show the text of a
	 * record.
	 */
	@Override
	public String toString() {
		return "ConnectorView[key=" + key + ", invoker=" + invoker + ", revision=" + revision + "]";
	}

}
