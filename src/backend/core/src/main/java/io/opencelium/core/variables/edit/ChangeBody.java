package io.opencelium.core.variables.edit;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.core.variables.shared.AddressRules;
import io.opencelium.core.variables.shared.FieldError;
import io.opencelium.core.variables.shared.FieldProblem;
import io.opencelium.core.variables.shared.FieldRules;
import io.opencelium.core.variables.shared.GlobalVariableBody;
import io.opencelium.core.variables.shared.GlobalVariableView;
import io.opencelium.core.variables.shared.WorkflowLimitRules;

/**
 * The body of a change of a global variable: 1 field or more of the fields of a make. A field that the body does not
 * have stays as it is. A JSON {@code null} gives the default of a field, but for the value it is the new value.
 * <p>
 * A secret global variable keeps its secret when the body has no value. 2 changes must also give the value, for each
 * sender and thus for the owner too: a new address, so that only an OpenCelium user who knows the secret can send it to
 * another place, and a change of {@code secret}, so that core never moves a value into the secret storage or out of it.
 *
 * @param body the fields of the body, not examined yet
 */
record ChangeBody(GlobalVariableBody body) {

	/**
	 * Examines the body against the rules of the fields, and puts the fields of the body into the fields of the global
	 * variable before the change. The rules are those of a make, so a JSON {@code null} for the name is a missing name,
	 * because the name has no default, and for the description and the workflow limit it removes them. The field
	 * {@code secret} selects the rules of the value and of the addresses, so an incorrect {@code secret} leaves these 2
	 * fields without an examination. The examination reads no workflow, so the access to the workflow keys is not a part
	 * of it.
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
		String description = fields.containsKey(FieldRules.DESCRIPTION)
				? FieldRules.description(fields.get(FieldRules.DESCRIPTION), errors) : current.description();
		List<String> workflows = fields.containsKey(FieldRules.WORKFLOWS)
				? WorkflowLimitRules.workflows(fields.get(FieldRules.WORKFLOWS), errors) : current.workflows();
		Optional<Boolean> secret = fields.containsKey(FieldRules.SECRET)
				? FieldRules.secret(fields.get(FieldRules.SECRET), errors) : Optional.of(current.secret());
		List<String> addresses = secret.map(isSecret -> addressesAfter(current, isSecret, errors)).orElse(null);
		Object value = secret.map(isSecret -> valueAfter(current, isSecret, addresses, errors)).orElse(null);
		FieldRules.unknownFields(fields.keySet(), errors);
		return errors.isEmpty()
				? new Examined.Accepted(name, value, description, workflows, secret.orElseThrow(), addresses)
				: new Examined.Refused(errors);
	}

	/**
	 * @param secret {@code true} when the global variable is secret after the change
	 * @return the addresses after the change; {@code null} for a global variable that is not secret, and when they break
	 *         a rule
	 */
	private List<String> addressesAfter(GlobalVariableView current, boolean secret, List<FieldError> errors) {
		Map<String, Object> fields = body.fields();
		if (fields.containsKey(FieldRules.ADDRESSES)) {
			return AddressRules.addresses(fields.get(FieldRules.ADDRESSES), secret, errors);
		}
		// A global variable that was not secret has no addresses, so a new secret gets the error of a missing field.
		return AddressRules.storedAddresses(secret ? current.addresses() : null, secret, errors);
	}

	/**
	 * @param secret    {@code true} when the global variable is secret after the change
	 * @param addresses the addresses after the change; {@code null} when there is none or when they break a rule
	 * @return the value after the change; {@code null} for a JSON {@code null}, and for a secret that stays
	 */
	private Object valueAfter(GlobalVariableView current, boolean secret, List<String> addresses,
			List<FieldError> errors) {
		Map<String, Object> fields = body.fields();
		if (fields.containsKey(FieldRules.VALUE)) {
			Object value = fields.get(FieldRules.VALUE);
			if (current.secret() && FieldRules.SECRET_MASK.equals(value)) {
				// The text of a read, sent back: it must not replace the secret, also when the body sets secret to false.
				errors.add(new FieldError(FieldRules.VALUE, FieldProblem.MASK_VALUE));
			}
			else {
				FieldRules.value(value, secret, errors);
			}
			return value;
		}
		if (secret != current.secret() || hasNewAddress(current, addresses)) {
			errors.add(new FieldError(FieldRules.VALUE, FieldProblem.MISSING_FIELD));
			return null;
		}
		return secret ? null : current.value();
	}

	/** The addresses before and after the change have the same form, so equal texts are the same address. */
	private static boolean hasNewAddress(GlobalVariableView current, List<String> addresses) {
		return addresses != null && !current.addresses().containsAll(addresses);
	}

	/** The result of the examination of the body of a change. */
	sealed interface Examined {

		/**
		 * Each field of the body obeys its rule.
		 *
		 * @param name        the name after the change
		 * @param value       the value after the change, a JSON value; {@code null} for a JSON {@code null}. For a secret
		 *                    global variable, the text of the new secret, or {@code null} when the stored secret stays
		 * @param description the description after the change, or {@code null}
		 * @param workflows   the workflow limit after the change; {@code null} when each workflow can use the global
		 *                    variable
		 * @param secret      {@code true} when the global variable is secret after the change
		 * @param addresses   the addresses after the change, each as {@code scheme://host:port}; {@code null} for a
		 *                    global variable that is not secret
		 */
		record Accepted(String name, Object value, String description, List<String> workflows, boolean secret,
				List<String> addresses) implements Examined {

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
