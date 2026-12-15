package io.opencelium.core.connector.shared;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The name, the description and the time limit of a connector. The constructor examines them with {@link FieldRules},
 * so a value of this type never holds a field that breaks a rule, and an operation that takes it can store it as it is.
 * <p>
 * The text of the value shows only the time limit, because a log line can show the text of a record.
 *
 * @param name           the connector name: 1 to 100 characters without a control character
 * @param description    the description of at most 1,000 characters, or {@code null}
 * @param timeoutSeconds the time limit of 1 request to the external system, a whole number from 1 to 300
 */
public record ConnectorFields(String name, String description, int timeoutSeconds) {

	/**
	 * @throws IllegalArgumentException when a field breaks its rule; the text names the fields and no value
	 */
	public ConnectorFields {
		List<FieldError> errors = new ArrayList<>();
		FieldRules.name(name, errors);
		FieldRules.description(description, errors);
		FieldRules.timeoutSeconds(timeoutSeconds, errors);
		if (!errors.isEmpty()) {
			throw new IllegalArgumentException("A connector field breaks its rule: "
					+ errors.stream().map(FieldError::field).collect(Collectors.joining(", ")) + ".");
		}
	}

	/** Without the name and the description. */
	@Override
	public String toString() {
		return "ConnectorFields[timeoutSeconds=" + timeoutSeconds + "]";
	}

}
