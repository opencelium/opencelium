package io.opencelium.startup.setup.values;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/// `check` gives the problem of a text, and `read` gives the value of a text without a problem. `shown` masks a secret.
public record SetupValue<T>(String key, String question, String help, String defaultValue,
		Function<String, Optional<String>> check, Function<String, T> read, UnaryOperator<String> shown,
		Optional<SetupProperty> property) {

	public SetupValue {
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(question, "question");
		Objects.requireNonNull(help, "help");
		Objects.requireNonNull(defaultValue, "defaultValue");
		Objects.requireNonNull(check, "check");
		Objects.requireNonNull(read, "read");
		Objects.requireNonNull(shown, "shown");
		Objects.requireNonNull(property, "property");
	}

	public static <T> SetupValue<T> of(String key, String question, String help, String defaultValue,
			Function<String, Optional<String>> check, Function<String, T> read) {
		return new SetupValue<>(key, question, help, defaultValue, check, read, UnaryOperator.identity(),
				Optional.empty());
	}

	public SetupValue<T> property(SetupProperty property) {
		return new SetupValue<>(key, question, help, defaultValue, check, read, shown, Optional.of(property));
	}

	public SetupValue<T> masked(UnaryOperator<String> shown) {
		return new SetupValue<>(key, question, help, defaultValue, check, read, shown, property);
	}

}
