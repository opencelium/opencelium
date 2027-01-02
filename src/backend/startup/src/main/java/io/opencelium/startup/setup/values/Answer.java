package io.opencelium.startup.setup.values;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/// An answer of the setup: its row in the summary, the variables that give it, and what it writes into the files. The
/// text is empty when no file gets the answer.
public record Answer(String label, String row, List<String> variables, Optional<SetupProperty> property,
		Optional<String> text) {

	public Answer {
		Objects.requireNonNull(label, "label");
		Objects.requireNonNull(row, "row");
		variables = List.copyOf(variables);
		Objects.requireNonNull(property, "property");
		Objects.requireNonNull(text, "text");
	}

	public static Answer given(String label, String row, SetupProperty property, String text) {
		return new Answer(label, row, List.of(), Optional.of(property), Optional.of(text));
	}

	/// The environment stays the only source: a copy in a file would apply at a later start without the variable.
	public static Answer fromEnvironment(String label, String shown, SetupProperty property, List<String> variables) {
		return new Answer(label, shown + "   (from " + String.join(", ", variables) + ")", variables,
				Optional.of(property), Optional.empty());
	}

	public static Answer inNoFile(String label, String row, List<String> variables) {
		return new Answer(label, row, variables, Optional.empty(), Optional.empty());
	}

	/// The value for application.yml. A secret gives only its placeholder, because the group can read this file.
	public Optional<Object> ymlValue() {
		if (property.flatMap(SetupProperty::secretVariable).isPresent()) {
			return envName().or(this::placeholderVariable).map(variable -> "${" + variable + "}");
		}
		return text.map(value -> switch (property.orElseThrow().form()) {
			case NUMBER -> Integer.valueOf(value);
			case FLAG -> Boolean.valueOf(value);
			case TEXT, PATH -> SpringPlaceholders.escaped(value);
		});
	}

	public Optional<String> envName() {
		return text.isPresent() ? property.flatMap(SetupProperty::secretVariable) : Optional.empty();
	}

	/// The variable of the environment that application.yml refers to, so that a start without it stops.
	public Optional<String> placeholderVariable() {
		return property.flatMap(SetupProperty::secretVariable).filter(variables::contains);
	}

	/// Without the text: it can be a secret, for example a database password.
	@Override
	public String toString() {
		return "Answer[label=" + label + ", row=" + row + ", variables=" + variables + "]";
	}

}
