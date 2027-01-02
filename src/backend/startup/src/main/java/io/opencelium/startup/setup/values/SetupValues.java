package io.opencelium.startup.setup.values;

import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

public record SetupValues(Map<String, String> values) {

	public static final SetupValues NONE = new SetupValues(Map.of());

	public SetupValues {
		values = Map.copyOf(values);
	}

	public Optional<String> get(String key) {
		return Optional.ofNullable(values.get(key));
	}

	/** Without the values: one of them can hold a secret, for example a database password. */
	@Override
	public String toString() {
		return "SetupValues" + new TreeSet<>(values.keySet());
	}

}
