package io.opencelium.core.variables.edit;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.opencelium.core.variables.shared.FieldError;
import io.opencelium.core.variables.shared.FieldRules;
import io.opencelium.core.variables.shared.GlobalVariableBody;
import io.opencelium.core.variables.shared.GlobalVariableView;

/**
 * The body of a change of a global variable: 1 field or more of the fields of a make. A field that the body does not
 * have stays as it is. A JSON {@code null} gives the default of a field, but for the value it is the new value.
 *
 * @param body the fields of the body, not examined yet
 */
record ChangeBody(GlobalVariableBody body) {

	/**
	 * Examines the body against the rules of the fields, and puts the fields of the body into the fields of the global
	 * variable before the change. The rules are those of a make, so a JSON {@code null} for the name is a missing name,
	 * because the name has no default, and for the description it removes the description.
	 *
	 * @param current the read form of the global variable before the change
	 * @return the fields of the global variable after the change, or each field of the body that breaks a rule: first
	 *         the fields of a global variable, then each other field in the order of the body
	 */
	Examined examine(GlobalVariableView current) {
		Map<String, Object> fields = body.fields();
		List<FieldError> errors = new ArrayList<>();
		String name = fields.containsKey(FieldRules.NAME) ? FieldRules.name(fields.get(FieldRules.NAME), errors)
				: current.name();
		Object value = current.value();
		if (fields.containsKey(FieldRules.VALUE)) {
			value = fields.get(FieldRules.VALUE);
			FieldRules.value(value, errors);
		}
		String description = fields.containsKey(FieldRules.DESCRIPTION)
				? FieldRules.description(fields.get(FieldRules.DESCRIPTION), errors) : current.description();
		FieldRules.unknownFields(fields.keySet(), errors);
		return errors.isEmpty() ? new Examined.Accepted(name, value, description) : new Examined.Refused(errors);
	}

	/** The result of the examination of the body of a change. */
	sealed interface Examined {

		/**
		 * Each field of the body obeys its rule.
		 *
		 * @param name        the name after the change
		 * @param value       the value after the change, a JSON value; {@code null} for a JSON {@code null}
		 * @param description the description after the change, or {@code null}
		 */
		record Accepted(String name, Object value, String description) implements Examined {

			/** Without the fields: a log line can show the text of a record. */
			@Override
			public String toString() {
				return "Accepted[]";
			}

		}

		/**
		 * At least 1 field of the body breaks a rule.
		 *
		 * @param errors 1 error for each field that breaks a rule
		 */
		record Refused(List<FieldError> errors) implements Examined {

			public Refused {
				errors = List.copyOf(errors);
			}

		}

	}

}
