package io.opencelium.core.connector.variables;

import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;

public sealed interface FilledConnector {

	/// `texts` has the stored texts by item name. `variables` has the answer for the connector owner for each name in
	/// them, never the one for the sender: the sender can have no access to a global variable of the connector.
	static FilledConnector of(List<InvokerItem> items, Map<String, String> texts,
			Map<String, ConnectorGlobalVariable> variables) {
		throw new UnsupportedOperationException();
	}

	/// `publicValues` has the values of the global variables, which can be private: no document, response or log line
	/// may get them.
	record Filled(Map<String, String> publicValues) implements FilledConnector {

	}

	/// `name` is `null` for an incorrect reference, which has no correct name.
	record Refused(String item, @Nullable String name) implements FilledConnector {

	}

}
