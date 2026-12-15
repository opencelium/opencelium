package io.opencelium.core.connector.values;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The values of a connector as its read shows them, against the current items of its invoker.
 *
 * @param values  each stored value of a public or a protected item, by item name, with {@code ****} for a value in the
 *                secret storage and for each value of a protected item
 * @param missing the name of each required item without a value; empty when each required item has a value
 */
public record ShownValues(Map<String, String> values, List<String> missing) {

	public ShownValues {
		values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
		missing = List.copyOf(missing);
	}

	/** Only the counts: a log line can show the text of a record, and a public value can be an address. */
	@Override
	public String toString() {
		return "ShownValues[values=" + values.size() + ", missing=" + missing.size() + "]";
	}

}
