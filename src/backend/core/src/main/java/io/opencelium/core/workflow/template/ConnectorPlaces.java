package io.opencelium.core.workflow.template;

import java.util.Map;

record ConnectorPlaces(Map<String, String> namesByConnectorKey) {

	static ConnectorPlaces of(Map<String, ?> draft, Map<String, String> givenNames) {
		throw new UnsupportedOperationException();
	}

	Map<String, Object> replaceKeysIn(Map<String, ?> draft) {
		throw new UnsupportedOperationException();
	}

}
