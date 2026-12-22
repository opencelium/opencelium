package io.opencelium.core.connector.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The read form of 1 connector.
 *
 * @param key                 the connector key
 * @param name                the connector name
 * @param description         the description, or {@code null}
 * @param invoker             the invoker key
 * @param timeoutSeconds      the time limit of 1 request to the external system
 * @param tlsCertificateCheck {@code false} when the connector does not check the TLS certificate of the external system
 * @param proxy               the proxy of the connector; it holds no proxy password
 * @param owner               the username of the owner, or {@code null} when the owner does not exist any more
 * @param values              each stored value by item name, with {@code ****} for a protected item
 * @param missing             the name of each required item without a value
 * @param addresses           the accepted addresses of the connector, each as {@code scheme://host:port} and each 1
 *                            time
 * @param test                the result of the last test of the connector, while the connector and its invoker are
 *                            as they were at that test; {@link TestResult#NOT_TESTED} for a connector without a test
 *                            result and after a change that resets it
 * @param session             the connector session: the valid values of step items that the connector keeps, while its
 *                            invoker is as it was when they were kept; {@link SessionState#NONE} for a connector
 *                            without a valid kept value and after a change that resets the test result
 * @param revision            the revision number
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
