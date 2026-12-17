package io.opencelium.core.connector.shared;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.core.connector.values.ConnectorValues;
import io.opencelium.core.proxy.ProxyMode;
import io.opencelium.execution.request.ProxyAddress;

/**
 * The rules of the field {@code proxy} of a connector, applied to the value as the JSON form of a body gives it. The
 * make and the change of the values examine the field with these rules only, so that a connector never has a proxy
 * that 1 of the 2 operations refuses. A value is a JSON object with {@code mode}: {@code inherit} and {@code none}
 * have no other field, and {@code own} has the proxy URL, and optionally the proxy username and the proxy password,
 * which needs the proxy username. A JSON {@code null} is {@code inherit}, as a make without the field is. Each method
 * adds 1 error to the list for each field that breaks a rule, and then gives {@code null}.
 * <p>
 * A change keeps the kept proxy password when it gives the same proxy URL and a proxy username without a proxy
 * password. With a new proxy URL and a proxy username, the change must give the proxy password again, also from the
 * owner. A proxy without a proxy username, {@code inherit} and {@code none} keep no proxy password.
 */
public final class ConnectorProxyRules {

	/** The name of the field in the body of a make and of a change of the values. */
	public static final String PROXY = "proxy";

	private static final String MODE = "mode";

	private static final String URL = "url";

	private static final String USERNAME = "username";

	private static final String PASSWORD = "password";

	private static final Set<String> FIELDS = Set.of(MODE, URL, USERNAME, PASSWORD);

	/** The most characters of the proxy URL, of the proxy username and of the proxy password. */
	private static final int MAX_LENGTH = 255;

	private static final int MIN_LENGTH = 1;

	private ConnectorProxyRules() {
	}

	/**
	 * The connector proxy of a make. A JSON {@code null} or no field gives {@code inherit}.
	 *
	 * @param value  the JSON form of the field {@code proxy}; {@code null} for a JSON {@code null} or no field
	 * @param errors the list that receives the errors of a value that breaks a rule
	 * @return the connector proxy of the new connector; {@code null} when the value breaks a rule
	 */
	public static ProxyChange forMake(Object value, List<FieldError> errors) {
		return examine(value, null, errors);
	}

	/**
	 * The connector proxy of a change that gives the field {@code proxy}: the full connector proxy after the change,
	 * with the rule of the kept proxy password against the stored connector proxy. A JSON {@code null} is
	 * {@code inherit}.
	 *
	 * @param value  the JSON form of the field {@code proxy}
	 * @param stored the connector proxy before the change
	 * @param errors the list that receives the errors of a value that breaks a rule
	 * @return the connector proxy after the change; {@code null} when the value breaks a rule
	 */
	public static ProxyChange forChange(Object value, ConnectorProxy stored, List<FieldError> errors) {
		return examine(value, stored, errors);
	}

	/**
	 * Whether a change sends the requests of the connector through another proxy than before: a change to
	 * {@code inherit} from another mode, a change to {@code own} from another mode, or another proxy URL of
	 * {@code own}, compared exactly. A new proxy username or proxy password at the same proxy URL, and a change to
	 * {@code none}, give no new proxy a request. A change of an OpenCelium user who is not the owner that sends the
	 * requests through another proxy must give each kept credential again.
	 *
	 * @param stored the connector proxy before the change
	 * @param after  the connector proxy after the change, as {@link #forChange} accepted it
	 * @return {@code true} when the requests go through another proxy after the change
	 */
	public static boolean sendsThroughAnotherProxy(ConnectorProxy stored, ProxyChange after) {
		return switch (after.mode()) {
			case NONE -> false;
			case INHERIT -> stored.mode() != ProxyMode.INHERIT;
			case OWN -> stored.mode() != ProxyMode.OWN || !after.url().equals(stored.url());
		};
	}

	/**
	 * @param stored the connector proxy before the change; {@code null} for a make
	 * @return the connector proxy after the operation; {@code null} when the value breaks a rule
	 */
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

	/** {@code inherit} and {@code none} have no proxy URL, no proxy username and no proxy password. */
	private static void rejectOwnFields(Map<?, ?> fields, List<FieldError> found) {
		for (String field : List.of(URL, USERNAME, PASSWORD)) {
			if (fields.get(field) != null) {
				found.add(error(field, FieldProblem.UNKNOWN_FIELD));
			}
		}
	}

	/**
	 * The proxy URL, the proxy username and the proxy password of the mode {@code own}, and the kept proxy password of
	 * the stored connector proxy.
	 */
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
			keepPassword = url.equals(stored.url());
			if (!keepPassword) {
				found.add(error(PASSWORD, FieldProblem.MISSING_FIELD));
			}
		}
		return new ProxyChange(ProxyMode.OWN, url, username, password, keepPassword);
	}

	/** A proxy URL of 255 characters or less, with the form of {@link ProxyAddress#parse}. */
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

	/** A text of 1 to 255 characters without a control character; a JSON {@code null} is no proxy username. */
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

	/** A text of 1 to 255 characters that is not the mask; a JSON {@code null} is no proxy password. */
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

	/** A character is a Unicode code point. */
	private static int length(String text) {
		return text.codePointCount(0, text.length());
	}

	private static boolean insideLimits(String text) {
		int length = length(text);
		return length >= MIN_LENGTH && length <= MAX_LENGTH;
	}

	/** @return {@code null}, the result of a field that breaks a rule */
	private static <T> T refuse(List<FieldError> found, String field, FieldProblem problem) {
		found.add(error(field, problem));
		return null;
	}

	/** The error of a field inside the field {@code proxy}, named {@code proxy.<field>}. */
	private static FieldError error(String field, FieldProblem problem) {
		return new FieldError(PROXY + "." + field, problem);
	}

}
