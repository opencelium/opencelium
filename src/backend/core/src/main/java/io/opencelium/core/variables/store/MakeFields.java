package io.opencelium.core.variables.store;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.core.variables.shared.FieldError;
import io.opencelium.core.variables.shared.FieldProblem;
import io.opencelium.core.variables.shared.FieldRules;
import io.opencelium.core.variables.shared.GlobalVariableBody;

/**
 * The examined fields of the body of a make. A field that breaks a rule is in {@code errors}, so that 1 response names
 * each of them, and the other components are correct only without an error.
 *
 * @param errors      1 error for each field that breaks a rule: first the fields of a global variable, then the fields
 *                    that a global variable does not have, in the order of the body
 * @param name        the name
 * @param value       the value, a JSON value; {@code null} for a JSON {@code null}
 * @param description the description; {@code null} when the body gives none
 */
record MakeFields(List<FieldError> errors, String name, Object value, String description) {

	private static final Set<String> FIELDS = Set.of(FieldRules.NAME, FieldRules.VALUE, FieldRules.DESCRIPTION);

	MakeFields {
		errors = List.copyOf(errors);
	}

	/** A value that is {@code null} is a correct value, so only a body without the field has no value. */
	static MakeFields examine(GlobalVariableBody body) {
		Map<String, Object> fields = body.fields();
		List<FieldError> errors = new ArrayList<>();
		String name = FieldRules.name(fields.get(FieldRules.NAME), errors);
		Object value = fields.get(FieldRules.VALUE);
		if (fields.containsKey(FieldRules.VALUE)) {
			FieldRules.value(value, errors);
		}
		else {
			errors.add(new FieldError(FieldRules.VALUE, FieldProblem.MISSING_FIELD));
		}
		String description = FieldRules.description(fields.get(FieldRules.DESCRIPTION), errors);
		fields.keySet()
			.stream()
			.filter(field -> !FIELDS.contains(field))
			.forEach(field -> errors.add(new FieldError(field, FieldProblem.UNKNOWN_FIELD)));
		return new MakeFields(errors, name, value, description);
	}

	/** Only the number of errors: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "MakeFields[errors=" + errors.size() + "]";
	}

}
