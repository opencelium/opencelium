package io.opencelium.core.connector.edit;

import java.util.List;
import java.util.Map;

import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.shared.FieldError;

/**
 * The body of a change of the fields of a connector, each field as the JSON form gives it: a {@link String} for a JSON
 * text, a {@link Number} for a JSON number, a {@link Boolean}, {@code null}, a {@link Map} for a JSON object and a
 * {@link List} for a JSON array. Nothing in it is examined yet.
 *
 * @param fields each field of the body, by field name; a JSON {@code null} stays a {@code null} value
 */
record FieldsChangeBody(Map<String, ?> fields) {

	/**
	 * Examines the body against the rules of the fields of a change, and puts the fields of the body into the fields of
	 * the connector before the change.
	 *
	 * @param current the read form of the connector before the change
	 * @return the name, the description and the time limit after the change, or each field of the body that breaks a
	 *         rule
	 */
	Examined examine(ConnectorView current) {
		throw new UnsupportedOperationException("Not implemented yet.");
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

		}

	}

}
