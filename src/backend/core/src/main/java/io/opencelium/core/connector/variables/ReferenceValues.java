package io.opencelium.core.connector.variables;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;

public record ReferenceValues(Map<String, Map<String, ConnectorGlobalVariable>> byConnectorOwner) {

	public ReferenceValues {
		byConnectorOwner = Collections.unmodifiableMap(new HashMap<>(byConnectorOwner));
	}

	Map<String, ConnectorGlobalVariable> of(String connectorOwner) {
		return byConnectorOwner.getOrDefault(connectorOwner, Map.of());
	}

	/// Without the names and the values, which can be private: a log line can show the text of a record.
	@Override
	public String toString() {
		return "ReferenceValues[connectorOwners=" + byConnectorOwner.size() + "]";
	}

}
