package io.opencelium.core.connector.shared;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.core.connector.values.ConnectorValues;
import io.opencelium.core.proxy.ProxyMode;
import io.opencelium.execution.request.ProxyAddress;

public final class ConnectorProxyRules {

	public static final String PROXY = "proxy";

	private static final String MODE = "mode";

	private static final String URL = "url";

	private static final String USERNAME = "username";

	private static final String PASSWORD = "password";

	private static final Set<String> FIELDS = Set.of(MODE, URL, USERNAME, PASSWORD);

	private static final int MAX_LENGTH = 255;

	private static final int MIN_LENGTH = 1;

	private ConnectorProxyRules() {
	}

	public static ProxyChange forMake(Object value, List<FieldError> errors) {
		return examine(value, null, errors);
	}

	public static ProxyChange forChange(Object value, ConnectorProxy stored, List<FieldError> errors) {
		return examine(value, stored, errors);
	}

	/**
	 * Another proxy gets the requests with the kept credentials, so only the person who controls them can change to it
	 * without giving them again. {@code none} gives them to no new party.
	 */
	public static boolean sendsThroughAnotherProxy(ConnectorProxy stored, ProxyChange after) {
		return switch (after.mode()) {
			case NONE -> false;
			case INHERIT -> stored.mode() != ProxyMode.INHERIT;
			case OWN -> stored.mode() != ProxyMode.OWN || !after.url().equals(stored.url());
		};
	}

	private static ProxyChange examine(Object value, ConnectorProxy stored, List<FieldError> errors) {
		if (value == null) {
			return new ProxyChange(ProxyMode.INHERIT, null, null, null, false);
		}
		if (!(value instanceof Map<?, ?> map) || !map.keySet().stream().allMatch(String.class::isInstance)) {
			errors.add(new FieldError(PROXY, FieldProblem.WRONG_TYPE));
			return null;
		}
		List<FieldError> found = new ArrayList<>();
		ProxyMode mode = mode(map.get(MODE), found);
		ProxyChange change = null;
		if (mode == ProxyMode.OWN) {
			change = own(map, stored, found);
		}
		else if (mode != null) {
			rejectOwnFields(map, found);
			change = new ProxyChange(mode, null, null, null, false);
		}
		for (Object field : map.keySet()) {
			if (!FIELDS.contains(field)) {
				found.add(error((String) field, FieldProblem.UNKNOWN_FIELD));
			}
		}
		errors.addAll(found);
		return found.isEmpty() ? change : null;
	}

	private static ProxyMode mode(Object value, List<FieldError> found) {
		if (value == null) {
			return refuse(found, MODE, FieldProblem.MISSING_FIELD);
		}
		if (!(value instanceof String text)) {
			return refuse(found, MODE, FieldProblem.WRONG_TYPE);
		}
		return ProxyMode.of(text).orElseGet(() -> refuse(found, MODE, FieldProblem.WRONG_FORM));
	}

	private static void rejectOwnFields(Map<?, ?> fields, List<FieldError> found) {
		for (String field : List.of(URL, USERNAME, PASSWORD)) {
			if (fields.get(field) != null) {
				found.add(error(field, FieldProblem.UNKNOWN_FIELD));
			}
		}
	}

	private static ProxyChange own(Map<?, ?> fields, ConnectorProxy stored, List<FieldError> found) {
		String url = url(fields.get(URL), found);
		String username = username(fields.get(USERNAME), found);
		String password = password(fields.get(PASSWORD), found);
		if (fields.get(PASSWORD) != null && fields.get(USERNAME) == null) {
			found.add(error(USERNAME, FieldProblem.MISSING_FIELD));
		}
		boolean keepPassword = false;
		if (found.isEmpty() && username != null && password == null && stored != null
				&& stored.mode() == ProxyMode.OWN && stored.passwordKept()) {
			// The kept proxy password must not go to another proxy. The owner must give it again too.
			keepPassword = url.equals(stored.url());
			if (!keepPassword) {
				found.add(error(PASSWORD, FieldProblem.MISSING_FIELD));
			}
		}
		return new ProxyChange(ProxyMode.OWN, url, username, password, keepPassword);
	}

	private static String url(Object value, List<FieldError> found) {
		if (value == null) {
			return refuse(found, URL, FieldProblem.MISSING_FIELD);
		}
		if (!(value instanceof String text)) {
			return refuse(found, URL, FieldProblem.WRONG_TYPE);
		}
		if (length(text) > MAX_LENGTH) {
			return refuse(found, URL, FieldProblem.OUTSIDE_LIMITS);
		}
		return ProxyAddress.parse(text).isPresent() ? text : refuse(found, URL, FieldProblem.WRONG_FORM);
	}

	private static String username(Object value, List<FieldError> found) {
		if (value == null) {
			return null;
		}
		if (!(value instanceof String text)) {
			return refuse(found, USERNAME, FieldProblem.WRONG_TYPE);
		}
		if (!insideLimits(text)) {
			return refuse(found, USERNAME, FieldProblem.OUTSIDE_LIMITS);
		}
		if (text.codePoints().anyMatch(Character::isISOControl)) {
			return refuse(found, USERNAME, FieldProblem.CONTROL_CHARACTER);
		}
		return text;
	}

	private static String password(Object value, List<FieldError> found) {
		if (value == null) {
			return null;
		}
		if (!(value instanceof String text)) {
			return refuse(found, PASSWORD, FieldProblem.WRONG_TYPE);
		}
		if (!insideLimits(text)) {
			return refuse(found, PASSWORD, FieldProblem.OUTSIDE_LIMITS);
		}
		return text.equals(ConnectorValues.MASK) ? refuse(found, PASSWORD, FieldProblem.MASK_VALUE) : text;
	}

	private static int length(String text) {
		return text.codePointCount(0, text.length());
	}

	private static boolean insideLimits(String text) {
		int length = length(text);
		return length >= MIN_LENGTH && length <= MAX_LENGTH;
	}

	private static <T> T refuse(List<FieldError> found, String field, FieldProblem problem) {
		found.add(error(field, problem));
		return null;
	}

	private static FieldError error(String field, FieldProblem problem) {
		return new FieldError(PROXY + "." + field, problem);
	}

}
