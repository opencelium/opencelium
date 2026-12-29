package io.opencelium.core.connector.test;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.core.connector.store.ConnectorForTest;
import io.opencelium.core.invoker.items.ItemAccess;

record RequestValues(List<ConfigItem> config, Map<String, String> publicValues,
		Supplier<Map<String, String>> protectedValues) {

	public RequestValues {
		config = List.copyOf(config);
		// Not Map.copyOf: it is very slow with many names of 1 hash code, which an OpenCelium user can choose.
		publicValues = Collections.unmodifiableMap(new HashMap<>(publicValues));
	}

	static RequestValues of(List<ConfigItem> config, ConnectorForTest connector) {
		Map<String, String> texts = connector.values().texts();
		Map<String, String> publicValues = new HashMap<>();
		Map<String, String> storedProtected = new HashMap<>();
		for (ConfigItem item : config) {
			String text = texts.get(item.name());
			if (text == null) {
				continue;
			}
			if (ItemAccess.PUBLIC.text().equals(item.access())) {
				publicValues.put(item.name(), text);
			}
			else if (ItemAccess.PROTECTED.text().equals(item.access())) {
				storedProtected.put(item.name(), text);
			}
		}
		return new RequestValues(config, publicValues, () -> {
			Map<String, String> protectedValues = new HashMap<>(storedProtected);
			protectedValues.putAll(connector.secrets().get());
			return protectedValues;
		});
	}

	/** Only the counts: a log line can show this text, and a value can be an address of an external system. */
	@Override
	public String toString() {
		return "RequestValues[items=" + config.size() + ", publicValues=" + publicValues.size() + "]";
	}

}
