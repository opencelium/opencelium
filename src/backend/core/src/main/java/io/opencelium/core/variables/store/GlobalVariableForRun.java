package io.opencelium.core.variables.store;

import java.util.List;

import io.opencelium.common.secret.SecretReference;

public record GlobalVariableForRun(String name, Object value, SecretReference secret, List<String> addresses) {

	public GlobalVariableForRun {
		addresses = List.copyOf(addresses);
	}

	/** Without the name, the value and the secret reference: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableForRun[secret=" + (secret != null) + "]";
	}

}
