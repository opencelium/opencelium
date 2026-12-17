package io.opencelium.core.connector.store;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.core.connector.shared.ConnectorProxyRules;
import io.opencelium.core.connector.shared.FieldError;
import io.opencelium.core.connector.shared.FieldProblem;
import io.opencelium.core.connector.shared.FieldRules;
import io.opencelium.core.connector.shared.ProxyChange;

/**
 * The rules of the body table of the make of a connector: the fields, their types and their limits. It examines each
 * field and names each field that breaks a rule, so that 1 response gives all errors of the body table. The rules of
 * the name, the description and the time limit are those of {@link FieldRules}, which the change of the fields uses
 * too, and those of the field {@code proxy} are those of {@link ConnectorProxyRules}, which the change of the values
 * uses too. The value rules for the items are not here: they need the invoker.
 */
final class BodyTable {

	static final String INVOKER = "invoker";

	static final String TLS_CERTIFICATE_CHECK = "tlsCertificateCheck";

	static final String VALUES = "values";

	private static final Set<String> FIELDS = Set.of(FieldRules.NAME, FieldRules.DESCRIPTION, INVOKER,
			FieldRules.TIMEOUT_SECONDS, TLS_CERTIFICATE_CHECK, ConnectorProxyRules.PROXY, VALUES);

	private BodyTable() {
	}

	/**
	 * The result of the examination of a body. A field that breaks a rule has a {@code null} component, and the
	 * component {@code errors} names it. A field that the body does not give, or gives as a JSON {@code null}, and that
	 * is optional has its default or no value, so it breaks no rule.
	 *
	 * @param errors              1 error for each field that breaks a rule: first the fields of the body table in their
	 *                            order, then the fields that the body table does not have, in the order of the body
	 * @param name                the connector name
	 * @param description         the description; {@code null} when the body gives none
	 * @param invoker             the invoker key
	 * @param timeoutSeconds      the time limit in seconds, 30 when the body gives none
	 * @param tlsCertificateCheck the TLS certificate check, {@code true} when the body gives none
	 * @param proxy               the connector proxy of the new connector, {@code inherit} when the body gives none
	 * @param values              the field {@code values} as the body gives it, empty when the body gives none
	 */
	record Examined(List<FieldError> errors, String name, String description, String invoker, Integer timeoutSeconds,
			Boolean tlsCertificateCheck, ProxyChange proxy, Map<String, ?> values) {

		/** Only the number of errors: the components hold the values of the body, which can be credentials. */
		@Override
		public String toString() {
			return "Examined[errors=" + errors.size() + "]";
		}

	}

	static Examined examine(MakeBody body) {
		Map<String, ?> fields = body.fields();
		List<FieldError> errors = new ArrayList<>();
		String name = FieldRules.name(fields.get(FieldRules.NAME), errors);
		String description = FieldRules.description(fields.get(FieldRules.DESCRIPTION), errors);
		String invoker = invoker(fields.get(INVOKER), errors);
		Integer timeoutSeconds = FieldRules.timeoutSeconds(fields.get(FieldRules.TIMEOUT_SECONDS), errors);
		Boolean tlsCertificateCheck = tlsCertificateCheck(fields.get(TLS_CERTIFICATE_CHECK), errors);
		ProxyChange proxy = ConnectorProxyRules.forMake(fields.get(ConnectorProxyRules.PROXY), errors);
		Map<String, ?> values = values(fields.get(VALUES), errors);
		for (String field : fields.keySet()) {
			if (!FIELDS.contains(field)) {
				errors.add(new FieldError(field, FieldProblem.UNKNOWN_FIELD));
			}
		}
		return new Examined(List.copyOf(errors), name, description, invoker, timeoutSeconds, tlsCertificateCheck, proxy,
				values);
	}

	/** Any text: the invoker key decides whether an invoker has it. */
	private static String invoker(Object value, List<FieldError> errors) {
		if (value == null) {
			return refuse(errors, INVOKER, FieldProblem.MISSING_FIELD);
		}
		if (!(value instanceof String text)) {
			return refuse(errors, INVOKER, FieldProblem.WRONG_TYPE);
		}
		return text;
	}

	private static Boolean tlsCertificateCheck(Object value, List<FieldError> errors) {
		if (value == null) {
			return Boolean.TRUE;
		}
		if (!(value instanceof Boolean check)) {
			return refuse(errors, TLS_CERTIFICATE_CHECK, FieldProblem.WRONG_TYPE);
		}
		return check;
	}

	/** A JSON object, whose item names are texts by the form of JSON. */
	@SuppressWarnings("unchecked")
	private static Map<String, ?> values(Object value, List<FieldError> errors) {
		if (value == null) {
			return Map.of();
		}
		if (!(value instanceof Map<?, ?> map) || !map.keySet().stream().allMatch(String.class::isInstance)) {
			return refuse(errors, VALUES, FieldProblem.WRONG_TYPE);
		}
		return (Map<String, ?>) map;
	}

	/** @return {@code null}, the component of a field that breaks a rule */
	private static <T> T refuse(List<FieldError> errors, String field, FieldProblem problem) {
		errors.add(new FieldError(field, problem));
		return null;
	}

}
