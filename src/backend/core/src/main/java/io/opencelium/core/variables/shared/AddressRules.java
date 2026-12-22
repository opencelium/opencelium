package io.opencelium.core.variables.shared;

import java.util.List;

/**
 * The rules of the field {@code addresses} of a secret global variable: the addresses that a request can send the
 * secret to. An address is the scheme, the host and the port of a URL.
 */
public final class AddressRules {

	private AddressRules() {
	}

	/**
	 * A list of 1 to 20 texts, each only the scheme {@code http} or {@code https}, a host and, optionally, a port.
	 * Without a port, the default port of the scheme applies. A text with a user part, a path, a query or a fragment is
	 * no address, also when that part is empty: no part of the text is removed silently. An address that the list has 2
	 * times, also in 2 forms, counts 2 times for the limit and is 1 time in the result. A JSON {@code null} is a missing
	 * field, because a secret global variable always has an address.
	 *
	 * @param value  the JSON form of the value; {@code null} for a JSON {@code null}
	 * @param errors the list that receives 1 error for a value that breaks a rule
	 * @return each address 1 time as {@code scheme://host:port}, in the order of its first place in the value, with the
	 *         scheme and the host in lower case and always with the port; {@code null} when the value breaks a rule
	 */
	public static List<String> addresses(Object value, List<FieldError> errors) {
		throw new UnsupportedOperationException();
	}

}
