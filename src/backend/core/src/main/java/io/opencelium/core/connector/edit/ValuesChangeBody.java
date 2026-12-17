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

/**
 * The body of a change of the values of a connector, each field as the JSON form gives it: a {@link String} for a JSON
 * text, a {@link Number} for a JSON number, a {@link Boolean}, {@code null}, a {@link Map} for a JSON object and a
 * {@link List} for a JSON array. Nothing in it is examined yet. Its text shows no value, because Spring writes the text
 * of a request body to the log, and a value of the body can be a credential.
 *
 * @param fields each field of the body, by field name; a JSON {@code null} stays a {@code null} value
 */
record ValuesChangeBody(Map<String, ?> fields) {

	static final String VALUES = "values";

	static final String TLS_CERTIFICATE_CHECK = "tlsCertificateCheck";

	static final String ACCEPT_ADDRESSES = "acceptAddresses";

	private static final Set<String> CHANGEABLE = Set.of(VALUES, TLS_CERTIFICATE_CHECK, ACCEPT_ADDRESSES,
			ConnectorProxyRules.PROXY);

	/** The JSON object of the request is the map: the delegating creator reads no field named {@code fields}. */
	@JsonCreator(mode = JsonCreator.Mode.DELEGATING)
	ValuesChangeBody {
		Objects.requireNonNull(fields, "fields");
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

	/**
	 * Examines the fields of the body against the body table of a change of the values. The rules of the items need the
	 * invoker, and the service of the store applies them. The field {@code values} must be a JSON object, and without
	 * it no item changes. The field {@code tlsCertificateCheck} must be a boolean: a JSON {@code null} gives the
	 * default {@code true}, and without it the stored check stays. The field {@code acceptAddresses} must be a boolean
	 * too: {@code true} sets the accepted addresses again, and a JSON {@code null}, {@code false} and no field keep the
	 * stored ones. The field {@code proxy} is the full connector proxy after the change, by the rules of
	 * {@link ConnectorProxyRules} against the stored connector proxy of the read form, and without it the stored proxy
	 * stays.
	 *
	 * @param current the read form of the connector before the change
	 * @return the values, the TLS certificate check, the acceptance of the addresses and the proxy of the change, or
	 *         each field of the body that breaks a rule: first {@code values}, {@code tlsCertificateCheck},
	 *         {@code acceptAddresses} and {@code proxy}, then each other field in the order of the body
	 */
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

	/** A JSON object, whose item names are texts by the form of JSON. */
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

	/** A boolean, or {@code null}, which is no acceptance, as a field that the body does not have. */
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

	/** Only the number of fields: no name and no value. */
	@Override
	public String toString() {
		return "ValuesChangeBody[fields=" + fields.size() + "]";
	}

	/** The result of the examination of the body of a change of the values. */
	sealed interface Examined {

		/**
		 * Each field of the body obeys its rule.
		 *
		 * @param values              the field {@code values} as the body gives it; empty when the body has none
		 * @param tlsCertificateCheck the TLS certificate check after the change
		 * @param acceptAddresses     {@code true} when the body sets the accepted addresses again
		 * @param proxy               the connector proxy after the change; {@code null} when the body has no field
		 *                            {@code proxy} and the stored proxy stays
		 */
		record Accepted(Map<String, ?> values, boolean tlsCertificateCheck, boolean acceptAddresses, ProxyChange proxy)
				implements Examined {

			public Accepted {
				values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
			}

			/** Only the number of values and whether the proxy changes: a value of the body can be a credential. */
			@Override
			public String toString() {
				return "Accepted[values=" + values.size() + ", tlsCertificateCheck=" + tlsCertificateCheck
						+ ", acceptAddresses=" + acceptAddresses + ", proxyChanges=" + (proxy != null) + "]";
			}

		}

		/**
		 * At least 1 field of the body breaks a rule.
		 *
		 * @param errors 1 error for each field that breaks a rule
		 */
		record Refused(List<FieldError> errors) implements Examined {

			public Refused {
				errors = List.copyOf(errors);
			}

		}

	}

}
