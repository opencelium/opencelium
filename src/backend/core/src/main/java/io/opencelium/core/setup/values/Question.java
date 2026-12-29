package io.opencelium.core.setup.values;

import java.util.Objects;

public record Question(ValueKey key, String label, String help, String defaultValue) {

	public Question {
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(label, "label");
		Objects.requireNonNull(help, "help");
		Objects.requireNonNull(defaultValue, "defaultValue");
	}

}
