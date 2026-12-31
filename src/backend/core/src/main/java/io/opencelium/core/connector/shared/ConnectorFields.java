package io.opencelium.core.connector.shared;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.connector.ConnectorLimits;

public record ConnectorFields(String name, String description, int timeoutSeconds, @Nullable ConnectorLimits limits) {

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

	/** Without the name and the description: a log line can show this text. */
	@Override
	public String toString() {
		return "ConnectorFields[timeoutSeconds=" + timeoutSeconds + "]";
	}

}
