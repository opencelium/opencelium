package io.opencelium.core.connector.test;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.core.connector.store.ConnectorForTest;
import io.opencelium.core.invoker.items.ItemAccess;

/**
 * The values that the Request Builder gets for the test request of a connector, by the items that the invoker has now:
 * the config with the access of each item, the text of each public item, and a supplier of the text of each other item.
 * The config is the one that gave the accepted addresses of the connector, so that an item whose value is in the secret
 * storage counts as protected here too and no secret takes part in an address. The stored text of an item that the
 * config marks as protected belongs to the protected values. An item that the config marks as private has no stored
 * value: the Request Builder makes its value from the text that the config gives it.
 *
 * @param config          the items of the config of the invoker, with the access that the request applies and the
 *                        encode and the text of each private item
 * @param publicValues    the stored text of each item that is public, by item name
 * @param protectedValues gives the text of each protected item, by item name, and decrypts the secrets of the connector
 *                        only when it is called
 */
record RequestValues(List<ConfigItem> config, Map<String, String> publicValues,
		Supplier<Map<String, String>> protectedValues) {

	public RequestValues {
		config = List.copyOf(config);
		// Not Map.copyOf: an OpenCelium user can choose many names with 1 hash code, and only a HashMap stays fast then.
		publicValues = Collections.unmodifiableMap(new HashMap<>(publicValues));
	}

	/**
	 * @param config    the items of the config of the invoker with the access that the accepted addresses use, as
	 *                  {@code ConnectorValues.addressConfig} gives it
	 * @param connector the connector with its stored values
	 * @return the values for the Request Builder; it decrypts no secret
	 */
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

	/** Only the counts: a value can be an address or a credential of an external system. */
	@Override
	public String toString() {
		return "RequestValues[items=" + config.size() + ", publicValues=" + publicValues.size() + "]";
	}

}
