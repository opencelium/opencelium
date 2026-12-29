package io.opencelium.core.variables.store;

import java.util.List;

/**
 * {@code value} is also {@code null} for a secret global variable, for one that the OpenCelium user cannot use, and for
 * a read without the values.
 */
public record GlobalVariableForCheck(String name, boolean usable, boolean insideLimit, boolean secret,
		List<String> addresses, Object value) {

	public GlobalVariableForCheck {
		addresses = List.copyOf(addresses);
	}

	/** Without the name, the addresses and the value: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableForCheck[usable=" + usable + ", insideLimit=" + insideLimit + ", secret=" + secret + "]";
	}

}
