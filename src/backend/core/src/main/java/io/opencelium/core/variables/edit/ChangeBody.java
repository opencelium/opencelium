package io.opencelium.core.variables.edit;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.opencelium.core.variables.shared.AddressRules;
import io.opencelium.core.variables.shared.FieldError;
import io.opencelium.core.variables.shared.FieldProblem;
import io.opencelium.core.variables.shared.FieldRules;
import io.opencelium.core.variables.shared.GlobalVariableBody;
import io.opencelium.core.variables.shared.GlobalVariableView;
import io.opencelium.core.variables.shared.WorkflowLimitRules;

record ChangeBody(GlobalVariableBody body) {

	static final String ACCEPT_ADDRESSES = "acceptAddresses";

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
		examineAcceptAddresses(secret, errors);
		Set<String> otherFields = new LinkedHashSet<>(fields.keySet());
		otherFields.remove(ACCEPT_ADDRESSES);
		FieldRules.unknownFields(otherFields, errors);
		return errors.isEmpty()
				? new Examined.Accepted(name, value, description, workflows, secret.orElseThrow(), addresses)
				: new Examined.Refused(errors);
	}

	/** Also for a value that equals the stored one: each write of a value makes the results of the connectors old. */
	boolean givesValue() {
		return body.fields().containsKey(FieldRules.VALUE);
	}

	boolean acceptsAddresses() {
		return Boolean.TRUE.equals(body.fields().get(ACCEPT_ADDRESSES));
	}

	private void examineAcceptAddresses(Optional<Boolean> secret, List<FieldError> errors) {
		Object accept = body.fields().get(ACCEPT_ADDRESSES);
		if (accept != null && !(accept instanceof Boolean)) {
			errors.add(new FieldError(ACCEPT_ADDRESSES, FieldProblem.WRONG_TYPE));
		}
		else if (acceptsAddresses() && secret.orElse(false)) {
			errors.add(new FieldError(ACCEPT_ADDRESSES, FieldProblem.NOT_PERMITTED));
		}
	}

	private List<String> addressesAfter(GlobalVariableView current, boolean secret, List<FieldError> errors) {
		Map<String, Object> fields = body.fields();
		if (fields.containsKey(FieldRules.ADDRESSES)) {
			return AddressRules.addresses(fields.get(FieldRules.ADDRESSES), secret, errors);
		}
		// A global variable that was not secret has no addresses, so a new secret gets the error of a missing field.
		return AddressRules.storedAddresses(secret ? current.addresses() : null, secret, errors);
	}

	private Object valueAfter(GlobalVariableView current, boolean secret, List<String> addresses,
			List<FieldError> errors) {
		Map<String, Object> fields = body.fields();
		if (givesValue()) {
			Object value = fields.get(FieldRules.VALUE);
			if (current.secret() && FieldRules.SECRET_MASK.equals(value)) {
				// The text of a read, sent back: it must not replace the secret, also when the body sets secret to
				// false.
				errors.add(new FieldError(FieldRules.VALUE, FieldProblem.MASK_VALUE));
			}
			else {
				FieldRules.value(value, secret, errors);
			}
			return value;
		}
		// Also for the owner: only an OpenCelium user who knows the secret can send it to a new address, and the new
		// owner of a moved global variable does not know it. A change of secret needs the value too: core moves no
		// stored value into the secret storage or out of it.
		if (secret != current.secret() || hasNewAddress(current, addresses) || !secret && acceptsAddresses()) {
			errors.add(new FieldError(FieldRules.VALUE, FieldProblem.MISSING_FIELD));
			return null;
		}
		return secret ? null : current.value();
	}

	private static boolean hasNewAddress(GlobalVariableView current, List<String> addresses) {
		return addresses != null && !current.addresses().containsAll(addresses);
	}

	sealed interface Examined {

		record Accepted(String name, Object value, String description, List<String> workflows, boolean secret,
				List<String> addresses) implements Examined {

			/** Without the fields: a log line can show the text of a record. */
			@Override
			public String toString() {
				return "Accepted[]";
			}

		}

		record Refused(List<FieldError> errors) implements Examined {

			public Refused {
				errors = List.copyOf(errors);
			}

		}

	}

}
