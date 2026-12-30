package io.opencelium.core.connector.variables;

import java.util.Map;

/// `valueIds` has a value ID for each global variable name of the connector, from the same read as the values. The value
/// ID is empty for a global variable that the connector owner cannot use.
public record FilledForTest(FilledConnector connector, Map<String, String> valueIds) {

	public FilledForTest {
		valueIds = Map.copyOf(valueIds);
	}

	/// Without the value IDs: a log line can show the text of a record.
	@Override
	public String toString() {
		return "FilledForTest[connector=" + connector + "]";
	}

}
