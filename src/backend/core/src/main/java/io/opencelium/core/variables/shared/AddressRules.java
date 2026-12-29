package io.opencelium.core.variables.shared;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestAddress;

public final class AddressRules {

	public static final int MAX_ADDRESSES = 20;

	/**
	 * {@link RequestAddress} ignores a user part, a path, a query and a fragment, and it removes a backslash before a
	 * colon. This form refuses them before, so that core removes no part of a text without a message.
	 */
	private static final Pattern ONLY_AN_ADDRESS = Pattern.compile("[^:/?#@\\\\]+://[^/?#@\\\\]+");

	private AddressRules() {
	}

	public static List<String> addresses(Object value, boolean secret, List<FieldError> errors) {
		// A limit for the memory: a list keeps the addresses of many global variables together.
		return addresses(value, secret, ProxyAddress.MAX_HOST_LENGTH, errors);
	}

	/**
	 * Without the limit for the length of a host: a stored address above it must not refuse a change of another field.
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
			// The check of a workflow and a run compare this text with the address of a request.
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

	private static List<String> refuse(List<FieldError> errors, FieldProblem problem) {
		errors.add(new FieldError(FieldRules.ADDRESSES, problem));
		return null;
	}

}
