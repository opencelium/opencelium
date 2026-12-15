package io.opencelium.core.connector.edit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonCreator;

import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.shared.FieldError;
import io.opencelium.core.connector.shared.FieldProblem;
import io.opencelium.core.connector.shared.FieldRules;

/**
 * The body of a change of the fields of a connector, each field as the JSON form gives it: a {@link String} for a JSON
 * text, a {@link Number} for a JSON number, a {@link Boolean}, {@code null}, a {@link Map} for a JSON object and a
 * {@link List} for a JSON array. Nothing in it is examined yet. Its text shows no value, because Spring writes the text
 * of a request body to the log, and a field outside the change can be a credential.
 *
 * @param fields each field of the body, by field name; a JSON {@code null} stays a {@code null} value
 */
record FieldsChangeBody(Map<String, ?> fields) {

	private static final Set<String> CHANGEABLE = Set.of(FieldRules.NAME, FieldRules.DESCRIPTION,
			FieldRules.TIMEOUT_SECONDS);

	/** The JSON object of the request is the map: the delegating creator reads no field named {@code fields}. */
	@JsonCreator(mode = JsonCreator.Mode.DELEGATING)
	FieldsChangeBody {
		Objects.requireNonNull(fields, "fields");
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

	/**
	 * Examines the body against the rules of the fields of a change, and puts the fields of the body into the fields of
	 * the connector before the change. A field that the body does not name keeps its value. The rules of the name, the
	 * description and the time limit are those of the make, so a JSON {@code null} for the name is a missing name, for
	 * the description it removes the description, and for the time limit it gives the default.
	 *
	 * @param current the read form of the connector before the change
	 * @return the name, the description and the time limit after the change, or each field of the body that breaks a
	 *         rule: first the name, the description and the time limit, then each other field in the order of the body
	 */
	Examined examine(ConnectorView current) {
		List<FieldError> errors = new ArrayList<>();
		String name = fields.containsKey(FieldRules.NAME) ? FieldRules.name(fields.get(FieldRules.NAME), errors)
				: current.name();
		String description = fields.containsKey(FieldRules.DESCRIPTION)
				? FieldRules.description(fields.get(FieldRules.DESCRIPTION), errors) : current.description();
		Integer timeoutSeconds = fields.containsKey(FieldRules.TIMEOUT_SECONDS)
				? FieldRules.timeoutSeconds(fields.get(FieldRules.TIMEOUT_SECONDS), errors)
				: Integer.valueOf(current.timeoutSeconds());
		for (String field : fields.keySet()) {
			if (!CHANGEABLE.contains(field)) {
				errors.add(new FieldError(field, FieldProblem.UNKNOWN_FIELD));
			}
		}
		return errors.isEmpty() ? new Examined.Accepted(name, description, timeoutSeconds)
				: new Examined.Refused(errors);
	}

	/** Only the number of fields: no name and no value. */
	@Override
	public String toString() {
		return "FieldsChangeBody[fields=" + fields.size() + "]";
	}

	/** The result of the examination of the body of a change of the fields. */
	sealed interface Examined {

		/**
		 * Each field of the body obeys its rule.
		 *
		 * @param name           the connector name after the change
		 * @param description    the description after the change, or {@code null}
		 * @param timeoutSeconds the time limit after the change, in seconds
		 */
		record Accepted(String name, String description, int timeoutSeconds) implements Examined {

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
