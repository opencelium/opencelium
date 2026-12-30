package io.opencelium.core.connector.test;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.core.connector.store.ConnectorForTest;
import io.opencelium.core.connector.variables.FilledConnector;
import io.opencelium.core.invoker.items.ItemAccess;

record RequestValues(List<ConfigItem> config, Map<String, String> publicValues,
		Supplier<Map<String, String>> protectedValues) {

	public RequestValues {
		config = List.copyOf(config);
		// Not Map.copyOf: it is very slow with many names of 1 hash code, which an OpenCelium user can choose.
		publicValues = Collections.unmodifiableMap(new HashMap<>(publicValues));
	}

	/** {@code secretsOfGlobalVariables} must give a text for each item of {@code filled.secrets()}. */
	static RequestValues of(List<ConfigItem> config, FilledConnector.Filled filled, ConnectorForTest connector,
			Supplier<Map<String, String>> secretsOfGlobalVariables) {
		Map<String, String> texts = connector.values().texts();
		Map<String, String> storedProtected = new HashMap<>();
		for (ConfigItem item : config) {
			String name = item.name();
			// The text of an item with a secret global variable is only its reference.
			if (texts.containsKey(name) && ItemAccess.PROTECTED.text().equals(item.access())
					&& !filled.secrets().containsKey(name)) {
				storedProtected.put(name, texts.get(name));
			}
		}
		return new RequestValues(config, filled.publicValues(), () -> {
			Map<String, String> protectedValues = new HashMap<>(storedProtected);
			protectedValues.putAll(connector.secrets().get());
			protectedValues.putAll(secretsOfGlobalVariables.get());
			return protectedValues;
		});
	}

	/** Only the counts: a log line can show this text, and a value can be an address of an external system. */
	@Override
	public String toString() {
		return "RequestValues[items=" + config.size() + ", publicValues=" + publicValues.size() + "]";
	}

}
