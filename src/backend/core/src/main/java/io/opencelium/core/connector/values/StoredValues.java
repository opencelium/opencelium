package io.opencelium.core.connector.values;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * The values of a connector as core keeps them, without a secret ID.
 *
 * @param texts       the stored text of each value, by item name
 * @param secretItems the name of each item whose value is in the secret storage
 */
public record StoredValues(Map<String, String> texts, Set<String> secretItems) {

	public StoredValues {
		texts = Collections.unmodifiableMap(new LinkedHashMap<>(texts));
		secretItems = Collections.unmodifiableSet(new LinkedHashSet<>(secretItems));
	}

	/**
	 * Only the counts: a stored text can be the value of an item that the invoker protects now, and each other stored
	 * text can be an address of the external system, and a log line can show the text of a record.
	 */
	@Override
	public String toString() {
		return "StoredValues[texts=" + texts.size() + ", secretItems=" + secretItems.size() + "]";
	}

}
