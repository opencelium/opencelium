package io.opencelium.core.variables.store;

import java.util.List;

/**
 * A stored global variable for the check of a workflow that names it, as 1 OpenCelium user sees it.
 *
 * @param name        the name
 * @param usable      {@code true} when the OpenCelium user has the access level {@code execute} or a higher one on it
 * @param insideLimit {@code true} when the workflow limit permits the workflow of the check; {@code false} also when the
 *                    OpenCelium user cannot use the global variable
 * @param secret      {@code true} for a secret global variable, also when the OpenCelium user cannot use it
 * @param addresses   the addresses that a request can send the secret to, each as {@code scheme://host:port}; empty for
 *                    a global variable that is not secret and for one that the OpenCelium user cannot use
 * @param value       the value, a JSON value; {@code null} for a JSON {@code null}, for a secret global variable, for one
 *                    that the OpenCelium user cannot use, and for a read without the values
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
