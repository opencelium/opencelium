package io.opencelium.core.connector.edit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonCreator;

import io.opencelium.core.connector.shared.ConnectorProxyRules;
import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.shared.FieldError;
import io.opencelium.core.connector.shared.FieldProblem;
import io.opencelium.core.connector.shared.ProxyChange;

record ValuesChangeBody(Map<String, ?> fields) {

	static final String VALUES = "values";

	static final String TLS_CERTIFICATE_CHECK = "tlsCertificateCheck";

	static final String ACCEPT_ADDRESSES = "acceptAddresses";

	private static final Set<String> CHANGEABLE = Set.of(VALUES, TLS_CERTIFICATE_CHECK, ACCEPT_ADDRESSES,
			ConnectorProxyRules.PROXY);

	@JsonCreator(mode = JsonCreator.Mode.DELEGATING)
	ValuesChangeBody {
		Objects.requireNonNull(fields, "fields");
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

	Examined examine(ConnectorView current) {
		List<FieldError> errors = new ArrayList<>();
		Map<String, ?> values = fields.containsKey(VALUES) ? values(fields.get(VALUES), errors) : Map.of();
		boolean tlsCertificateCheck = fields.containsKey(TLS_CERTIFICATE_CHECK)
				? tlsCertificateCheck(fields.get(TLS_CERTIFICATE_CHECK), errors) : current.tlsCertificateCheck();
		boolean acceptAddresses = acceptAddresses(fields.get(ACCEPT_ADDRESSES), errors);
		ProxyChange proxy = fields.containsKey(ConnectorProxyRules.PROXY)
				? ConnectorProxyRules.forChange(fields.get(ConnectorProxyRules.PROXY), current.proxy(), errors) : null;
		for (String field : fields.keySet()) {
			if (!CHANGEABLE.contains(field)) {
				errors.add(new FieldError(field, FieldProblem.UNKNOWN_FIELD));
			}
		}
		return errors.isEmpty() ? new Examined.Accepted(values, tlsCertificateCheck, acceptAddresses, proxy)
				: new Examined.Refused(errors);
	}

	@SuppressWarnings("unchecked")
	private static Map<String, ?> values(Object value, List<FieldError> errors) {
		if (!(value instanceof Map<?, ?> map) || !map.keySet().stream().allMatch(String.class::isInstance)) {
			errors.add(new FieldError(VALUES, FieldProblem.WRONG_TYPE));
			return Map.of();
		}
		return (Map<String, ?>) map;
	}

	private static boolean tlsCertificateCheck(Object value, List<FieldError> errors) {
		if (value == null) {
			return true;
		}
		if (!(value instanceof Boolean check)) {
			errors.add(new FieldError(TLS_CERTIFICATE_CHECK, FieldProblem.WRONG_TYPE));
			return true;
		}
		return check;
	}

	private static boolean acceptAddresses(Object value, List<FieldError> errors) {
		if (value == null) {
			return false;
		}
		if (!(value instanceof Boolean accept)) {
			errors.add(new FieldError(ACCEPT_ADDRESSES, FieldProblem.WRONG_TYPE));
			return false;
		}
		return accept;
	}

	@Override
	public String toString() {
		// Only the number of fields: Spring writes the text of a request body to the log.
		return "ValuesChangeBody[fields=" + fields.size() + "]";
	}

	sealed interface Examined {

		record Accepted(Map<String, ?> values, boolean tlsCertificateCheck, boolean acceptAddresses, ProxyChange proxy)
				implements Examined {

			public Accepted {
				values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
			}

			@Override
			public String toString() {
				// Only the number of values: a log line can show this text, and a value can be a credential.
				return "Accepted[values=" + values.size() + ", tlsCertificateCheck=" + tlsCertificateCheck
						+ ", acceptAddresses=" + acceptAddresses + ", proxyChanges=" + (proxy != null) + "]";
			}

		}

		record Refused(List<FieldError> errors) implements Examined {

			public Refused {
				errors = List.copyOf(errors);
			}

		}

	}

}
