package io.opencelium.core.variables.shared;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestAddress;

/**
 * The rules of the field {@code addresses} of a secret global variable: the addresses that a request can send the
 * secret to. An address is the scheme, the host and the port of a URL, in the form that {@link RequestAddress} gives the
 * URL of a request, so that the 2 can be compared as texts.
 */
public final class AddressRules {

	public static final int MAX_ADDRESSES = 20;

	/**
	 * A scheme, {@code ://}, and a text without the start or the end of another part of a URL: a user part, a path, a
	 * query or a fragment. {@link RequestAddress} ignores these parts, so this form refuses them before. It also refuses
	 * a backslash, which {@link RequestAddress} reads as an escape and removes.
	 */
	private static final Pattern ONLY_AN_ADDRESS = Pattern.compile("[^:/?#@\\\\]+://[^/?#@\\\\]+");

	private AddressRules() {
	}

	/**
	 * The rule of the addresses for the kind of the global variable. A secret one has the rule of
	 * {@link #addresses(Object, List)}, and one that is not secret has no address.
	 *
	 * @param value  the JSON form of the value; {@code null} for a JSON {@code null}
	 * @param secret {@code true} for a secret global variable
	 * @param errors the list that receives 1 error for a value that breaks a rule
	 * @return the addresses of a secret global variable; {@code null} for one that is not secret and when the value
	 *         breaks a rule
	 */
	public static List<String> addresses(Object value, boolean secret, List<FieldError> errors) {
		return addresses(value, secret, ProxyAddress.MAX_HOST_LENGTH, errors);
	}

	/**
	 * The rule of {@link #addresses(Object, boolean, List)} without the limit for the length of a host. Only a new
	 * address needs that limit: a stored address above it stays, and it does not refuse a change of another field.
	 *
	 * @param stored the addresses of the global variable that core keeps; {@code null} when it has none
	 * @param secret {@code true} for a secret global variable
	 * @param errors the list that receives 1 error for a value that breaks a rule
	 * @return the addresses of a secret global variable; {@code null} for one that is not secret and when the value
	 *         breaks a rule
	 */
	public static List<String> storedAddresses(List<String> stored, boolean secret, List<FieldError> errors) {
		return addresses(stored, secret, Integer.MAX_VALUE, errors);
	}

	private static List<String> addresses(Object value, boolean secret, int maxHostLength, List<FieldError> errors) {
		if (secret) {
			return addresses(value, maxHostLength, errors);
		}
		return value == null ? null : refuse(errors, FieldProblem.NOT_PERMITTED);
	}

	/**
	 * A list of 1 to 20 texts, each only the scheme {@code http} or {@code https}, a host and, optionally, a port. The
	 * host has {@value ProxyAddress#MAX_HOST_LENGTH} characters or less, because core keeps the addresses of many global
	 * variables in memory together. The rule is only here: {@link RequestAddress} also gives the addresses of the
	 * connectors, which have no such limit.
	 * <p>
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
		return addresses(value, ProxyAddress.MAX_HOST_LENGTH, errors);
	}

	private static List<String> addresses(Object value, int maxHostLength, List<FieldError> errors) {
		if (value == null) {
			return refuse(errors, FieldProblem.MISSING_FIELD);
		}
		if (!(value instanceof List<?> texts) || !texts.stream().allMatch(String.class::isInstance)) {
			return refuse(errors, FieldProblem.WRONG_TYPE);
		}
		if (texts.isEmpty() || texts.size() > MAX_ADDRESSES) {
			return refuse(errors, FieldProblem.OUTSIDE_LIMITS);
		}
		Set<String> addresses = new LinkedHashSet<>();
		for (Object text : texts) {
			Optional<RequestAddress> address = addressOf((String) text);
			if (address.isEmpty()) {
				return refuse(errors, FieldProblem.WRONG_FORM);
			}
			if (address.get().host().length() > maxHostLength) {
				return refuse(errors, FieldProblem.OUTSIDE_LIMITS);
			}
			addresses.add(address.get().text());
		}
		return List.copyOf(addresses);
	}

	/** Without an item of a config, {@link RequestAddress} gives no address for a text with a placeholder. */
	private static Optional<RequestAddress> addressOf(String text) {
		if (!ONLY_AN_ADDRESS.matcher(text).matches()) {
			return Optional.empty();
		}
		return RequestAddress.of(text, List.of(), Map.of());
	}

	/** @return {@code null}, the result of a value that breaks a rule */
	private static List<String> refuse(List<FieldError> errors, FieldProblem problem) {
		errors.add(new FieldError(FieldRules.ADDRESSES, problem));
		return null;
	}

}
