package io.opencelium.core.variables.store;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.secret.SecretReference;

/// `value` is `null` for a secret global variable, and for the value `null`.
public record GlobalVariableForConnector(String name, @Nullable Object value, @Nullable SecretReference secret,
		List<String> addresses, String valueId) {

	public GlobalVariableForConnector {
		addresses = List.copyOf(addresses);
	}

	/// Without the name, the value, the secret reference and the value ID: a log line can show the text of a record.
	@Override
	public String toString() {
		return "GlobalVariableForConnector[secret=" + (secret != null) + "]";
	}

}
