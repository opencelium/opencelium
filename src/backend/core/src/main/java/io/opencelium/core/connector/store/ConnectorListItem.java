package io.opencelium.core.connector.store;

import java.util.Locale;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.connector.shared.TestResult;

/**
 * A connector of the list for the OpenCelium user who lists. The list shows no value of the connector. The text of the
 * value shows no connector name, description or username, because a log line can show it.
 *
 * @param key         the connector key
 * @param name        the connector name
 * @param description the description, or {@code null} when the connector has none
 * @param invoker     the invoker key
 * @param owner       the current username of the owner of the connector, or {@code null} when no user of the current
 *                    tenant has the ID of the owner
 * @param access      the access level of the OpenCelium user who lists, as a text in lower case, for example
 *                    {@code view}; the owner has {@code admin}
 * @param test        the result of the last test of the connector, while the connector and its invoker are as they
 *                    were at that test; {@link TestResult#NOT_TESTED} for a connector without a test result and after
 *                    a change that resets it
 */
record ConnectorListItem(String key, String name, String description, String invoker, String owner, String access,
		TestResult test) {

	/**
	 * @param summary  the connector in the list
	 * @param username the current username of the owner of the connector, or {@code null} when it is not known
	 * @param level    the access level of the OpenCelium user who lists on the connector
	 * @param test     the result of the last test that the list shows
	 */
	static ConnectorListItem of(ConnectorSummary summary, String username, AccessLevel level, TestResult test) {
		return new ConnectorListItem(summary.key(), summary.name(), summary.description(), summary.invoker(), username,
				level.name().toLowerCase(Locale.ROOT), test);
	}

	@Override
	public String toString() {
		return "ConnectorListItem[key=" + key + ", invoker=" + invoker + ", access=" + access + "]";
	}

}
