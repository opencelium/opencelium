package io.opencelium.core.variables.shared;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The fields of a global variable that its OpenCelium users give: the name, the value and the description. The
 * constructor examines them with {@link FieldRules}, so a value of this type never holds a field that breaks a rule, and
 * an operation that takes it can store it as it is.
 *
 * @param name        the name
 * @param value       the value, a JSON value; {@code null} for a JSON {@code null}
 * @param description the description, or {@code null}
 */
public record GlobalVariableFields(String name, Object value, String description) {

	/**
	 * @throws IllegalArgumentException when a field breaks its rule; the text names the fields and no value
	 */
	public GlobalVariableFields {
		List<FieldError> errors = new ArrayList<>();
		FieldRules.name(name, errors);
		FieldRules.value(value, errors);
		FieldRules.description(description, errors);
		if (!errors.isEmpty()) {
			throw new IllegalArgumentException("A field of a global variable breaks its rule: "
					+ errors.stream().map(FieldError::field).collect(Collectors.joining(", ")) + ".");
		}
	}

	/** Without the fields: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableFields[]";
	}

}
