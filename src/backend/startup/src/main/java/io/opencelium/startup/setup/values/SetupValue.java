package io.opencelium.startup.setup.values;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import io.opencelium.startup.BootstrapPropertyException;

/// `check` gives the problem of a text, and `read` gives the value of a text without a problem. `shown` gives the text for
/// the screen, for example with a mask for a secret.
public record SetupValue<T>(String key, String question, String help, String defaultValue,
		Function<String, Optional<String>> check, Function<String, T> read, UnaryOperator<String> shown,
		Optional<SetupProperty> property) {

	private static final UnaryOperator<String> AS_TYPED = text -> text;

	private static final UnaryOperator<String> MASKED = text -> "***";

	public SetupValue {
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(question, "question");
		Objects.requireNonNull(help, "help");
		Objects.requireNonNull(defaultValue, "defaultValue");
		Objects.requireNonNull(check, "check");
		Objects.requireNonNull(read, "read");
		Objects.requireNonNull(shown, "shown");
		Objects.requireNonNull(property, "property");
		// A description that gives no mask must not show a secret.
		if (shown == AS_TYPED && property.flatMap(SetupProperty::secretVariable).isPresent()) {
			shown = MASKED;
		}
	}

	public static <T> SetupValue<T> of(String key, String question, String help, String defaultValue,
			Function<String, Optional<String>> check, Function<String, T> read) {
		return new SetupValue<>(key, question, help, defaultValue, check, read, AS_TYPED, Optional.empty());
	}

	/// For a `read` that checks the text too: it throws with the problem, as the start of the application does.
	public static <T> SetupValue<T> checked(String key, String question, String help, String defaultValue,
			Function<String, T> read) {
		Function<String, Optional<String>> check = text -> {
			try {
				read.apply(text);
				return Optional.empty();
			}
			catch (BootstrapPropertyException ex) {
				return Optional.of(ex.getMessage());
			}
		};
		return of(key, question, help, defaultValue, check, read);
	}

	public SetupValue<T> property(SetupProperty property) {
		return new SetupValue<>(key, question, help, defaultValue, check, read, shown, Optional.of(property));
	}

	public SetupValue<T> masked(UnaryOperator<String> shown) {
		return new SetupValue<>(key, question, help, defaultValue, check, read, shown, property);
	}

}
