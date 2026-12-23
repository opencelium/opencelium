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

/**
 * The examined fields of the body of a make. A field that breaks a rule is in {@code errors}, so that 1 response names
 * each of them, and the other components are correct only without an error.
 *
 * @param errors      1 error for each field that breaks a rule: first the fields of a global variable, then the fields
 *                    that a global variable does not have, in the order of the body
 * @param name        the name
 * @param value       the value, a JSON value; {@code null} for a JSON {@code null}. For a secret global variable, the
 *                    text of the new secret
 * @param description the description; {@code null} when the body gives none
 * @param workflows   the workflow keys of the workflow limit, not examined for the access of the owner; {@code null} when
 *                    each workflow can use the global variable
 * @param secret      {@code true} for a secret global variable
 * @param addresses   the addresses that a request can send the secret to, each as {@code scheme://host:port};
 *                    {@code null} for a global variable that is not secret
 */
record MakeFields(List<FieldError> errors, String name, Object value, String description, List<String> workflows,
		boolean secret, List<String> addresses) {

	MakeFields {
		errors = List.copyOf(errors);
	}

	/**
	 * The field {@code secret} selects the rules of the value and of the addresses, so an incorrect {@code secret} leaves
	 * these 2 fields without an examination. A value that is {@code null} can be a correct value, so only a body without
	 * the field has no value.
	 */
	static MakeFields examine(GlobalVariableBody body) {
		Map<String, Object> fields = body.fields();
		List<FieldError> errors = new ArrayList<>();
		String name = FieldRules.name(fields.get(FieldRules.NAME), errors);
		Optional<Boolean> secret = FieldRules.secret(fields.get(FieldRules.SECRET), errors);
		Object value = fields.get(FieldRules.VALUE);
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
