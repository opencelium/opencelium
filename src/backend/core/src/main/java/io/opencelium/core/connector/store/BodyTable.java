package io.opencelium.core.connector.store;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.core.connector.shared.ConnectorProxyRules;
import io.opencelium.core.connector.shared.FieldError;
import io.opencelium.core.connector.shared.FieldProblem;
import io.opencelium.core.connector.shared.FieldRules;
import io.opencelium.core.connector.shared.ProxyChange;

final class BodyTable {

	static final String INVOKER = "invoker";

	static final String TLS_CERTIFICATE_CHECK = "tlsCertificateCheck";

	static final String VALUES = "values";

	private static final Set<String> FIELDS = Set.of(FieldRules.NAME, FieldRules.DESCRIPTION, INVOKER,
			FieldRules.TIMEOUT_SECONDS, TLS_CERTIFICATE_CHECK, ConnectorProxyRules.PROXY, VALUES);

	private BodyTable() {
	}

	/** The component of a field that breaks a rule is {@code null}, and {@code errors} names the field. */
	record Examined(List<FieldError> errors, String name, String description, String invoker, Integer timeoutSeconds,
			Boolean tlsCertificateCheck, ProxyChange proxy, @Nullable ConnectorLimits limits, Map<String, ?> values) {

		Examined(List<FieldError> errors, String name, String description, String invoker, Integer timeoutSeconds,
				Boolean tlsCertificateCheck, ProxyChange proxy, Map<String, ?> values) {
			this(errors, name, description, invoker, timeoutSeconds, tlsCertificateCheck, proxy, null, values);
		}

		/** Only the number of errors: a log line can show this text, and a value of the body can be a credential. */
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

	private static <T> T refuse(List<FieldError> errors, String field, FieldProblem problem) {
		errors.add(new FieldError(field, problem));
		return null;
	}

}
