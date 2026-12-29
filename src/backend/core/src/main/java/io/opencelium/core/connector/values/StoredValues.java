package io.opencelium.core.connector.values;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * A text can be a secret now: its item was public when the connector got the text, and the invoker protected the item
 * later.
 */
public record StoredValues(Map<String, String> texts, Set<String> secretItems) {

	public StoredValues {
		texts = Collections.unmodifiableMap(new LinkedHashMap<>(texts));
		secretItems = Collections.unmodifiableSet(new LinkedHashSet<>(secretItems));
	}

	/** Only the counts: a log line can show this text, and a text can be a secret. */
	@Override
	public String toString() {
		return "StoredValues[texts=" + texts.size() + ", secretItems=" + secretItems.size() + "]";
	}

}
