package io.opencelium.core.variables.store;

import org.jspecify.annotations.Nullable;

/// `value` is `null` for a secret global variable, and for the value `null`.
public record GlobalVariableForConnector(String name, boolean secret, @Nullable Object value, String valueId) {

	/// Without the name, the value and the value ID: a log line can show the text of a record.
	@Override
	public String toString() {
		return "GlobalVariableForConnector[secret=" + secret + "]";
	}

}
