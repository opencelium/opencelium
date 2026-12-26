package io.opencelium.core.variables.shared;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The fields of a global variable after a change, as its OpenCelium users give them. The constructor examines them with
 * {@link FieldRules}, {@link WorkflowLimitRules} and {@link AddressRules}, so a value of this type never holds a field
 * that breaks a rule, and an operation that takes it can store it as it is. The limit for the length of the host of an
 * address is the exception: it applies only to the addresses of a body, because a change keeps a stored address.
 *
 * @param name        the name
 * @param value       the value, a JSON value; {@code null} for a JSON {@code null}. For a secret global variable, the
 *                    text of the new secret, or {@code null} when the stored secret stays
 * @param description the description, or {@code null}
 * @param workflows   the workflow limit: the keys of the only workflows that can use the global variable; {@code null}
 *                    when each workflow can use it
 * @param secret      {@code true} for a secret global variable
 * @param addresses   the addresses that a request can send the secret to, each as {@code scheme://host:port};
 *                    {@code null} for a global variable that is not secret
 */
public record GlobalVariableFields(String name, Object value, String description, List<String> workflows,
		boolean secret, List<String> addresses) {

	/**
	 * @throws IllegalArgumentException when a field breaks its rule; the text names the fields and no value
	 */
	public GlobalVariableFields {
		List<FieldError> errors = new ArrayList<>();
		FieldRules.name(name, errors);
		if (!keepsSecret(secret, value)) {
			FieldRules.value(value, secret, errors);
		}
		FieldRules.description(description, errors);
		workflows = WorkflowLimitRules.workflows(workflows, errors);
		addresses = AddressRules.storedAddresses(addresses, secret, errors);
		if (!errors.isEmpty()) {
			throw new IllegalArgumentException("A field of a global variable breaks its rule: "
					+ errors.stream().map(FieldError::field).collect(Collectors.joining(", ")) + ".");
		}
	}

	/** @return {@code true} when the global variable is secret and its stored secret stays */
	public boolean keepsSecret() {
		return keepsSecret(secret, value);
	}

	private static boolean keepsSecret(boolean secret, Object value) {
		return secret && value == null;
	}

	/** Without the fields: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableFields[]";
	}

}
