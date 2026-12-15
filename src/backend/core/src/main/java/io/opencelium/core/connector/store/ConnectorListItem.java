package io.opencelium.core.connector.store;

/**
 * A connector of the list for the OpenCelium user who lists. The list shows no value of the connector. The text of the
 * value shows no connector name, description or username, because a log line can show it.
 *
 * @param key         the connector key
 * @param name        the connector name
 * @param description the description, or {@code null} when the connector has none
 * @param invoker     the invoker key
 * @param owner       the current username of the owner of the connector
 */
record ConnectorListItem(String key, String name, String description, String invoker, String owner) {

	@Override
	public String toString() {
		return "ConnectorListItem[key=" + key + ", invoker=" + invoker + "]";
	}

}
