package io.opencelium.startup.setup.values;

import java.util.Objects;
import java.util.Optional;

/// The property that a value gives to the start. With a secret variable, application.yml only refers to this variable,
/// and the env file has the value.
public record SetupProperty(String name, Form form, Optional<String> secretVariable) {

	public enum Form {

		TEXT,

		NUMBER,

		PATH,

		/// A yes/no question, which gives `true` or `false`.
		FLAG

	}

	public SetupProperty {
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(form, "form");
		Objects.requireNonNull(secretVariable, "secretVariable");
	}

	public static SetupProperty text(String name) {
		return new SetupProperty(name, Form.TEXT, Optional.empty());
	}

	public static SetupProperty number(String name) {
		return new SetupProperty(name, Form.NUMBER, Optional.empty());
	}

	public static SetupProperty path(String name) {
		return new SetupProperty(name, Form.PATH, Optional.empty());
	}

	public static SetupProperty flag(String name) {
		return new SetupProperty(name, Form.FLAG, Optional.empty());
	}

	public static SetupProperty secret(String name, String variable) {
		return new SetupProperty(name, Form.TEXT, Optional.of(variable));
	}

}
