package io.opencelium.core.variables.store;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.core.variables.shared.AddressRules;
import io.opencelium.core.variables.shared.FieldError;
import io.opencelium.core.variables.shared.FieldProblem;
import io.opencelium.core.variables.shared.FieldRules;
import io.opencelium.core.variables.shared.GlobalVariableBody;
import io.opencelium.core.variables.shared.WorkflowLimitRules;

/** The other components are correct only while {@code errors} is empty. */
record MakeFields(List<FieldError> errors, String name, Object value, String description, List<String> workflows,
		boolean secret, List<String> addresses) {

	MakeFields {
		errors = List.copyOf(errors);
	}

	static MakeFields examine(GlobalVariableBody body) {
		Map<String, Object> fields = body.fields();
		List<FieldError> errors = new ArrayList<>();
		String name = FieldRules.name(fields.get(FieldRules.NAME), errors);
		Optional<Boolean> secret = FieldRules.secret(fields.get(FieldRules.SECRET), errors);
		Object value = fields.get(FieldRules.VALUE);
		// Not a check for null: a JSON null can be a correct value, and only a body without the field has none.
		if (fields.containsKey(FieldRules.VALUE)) {
			secret.ifPresent(isSecret -> FieldRules.value(value, isSecret, errors));
		}
		else {
			errors.add(new FieldError(FieldRules.VALUE, FieldProblem.MISSING_FIELD));
		}
		String description = FieldRules.description(fields.get(FieldRules.DESCRIPTION), errors);
		List<String> workflows = WorkflowLimitRules.workflows(fields.get(FieldRules.WORKFLOWS), errors);
		List<String> addresses = secret
			.map(isSecret -> AddressRules.addresses(fields.get(FieldRules.ADDRESSES), isSecret, errors))
			.orElse(null);
		FieldRules.unknownFields(fields.keySet(), errors);
		return new MakeFields(errors, name, value, description, workflows, secret.orElse(false), addresses);
	}

	/** Only the number of errors: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "MakeFields[errors=" + errors.size() + "]";
	}

}
