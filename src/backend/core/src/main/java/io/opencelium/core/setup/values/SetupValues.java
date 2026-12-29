package io.opencelium.core.setup.values;

import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

public record SetupValues(Map<ValueKey, String> values) {

	public static final SetupValues NONE = new SetupValues(Map.of());

	public SetupValues {
		values = Map.copyOf(values);
	}

	public Optional<String> get(ValueKey key) {
		return Optional.ofNullable(values.get(key));
	}

	/** Without the values: the MongoDB URI can hold the database password. */
	@Override
	public String toString() {
		return "SetupValues" + new TreeSet<>(values.keySet());
	}

}
