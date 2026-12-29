package io.opencelium.core.variables.shared;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

public record GlobalVariableFields(String name, Object value, String description, List<String> workflows,
		boolean secret, List<String> addresses) {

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
