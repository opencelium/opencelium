package io.opencelium.core.connector.edit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonCreator;
import org.jspecify.annotations.Nullable;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.shared.FieldError;
import io.opencelium.core.connector.shared.FieldProblem;
import io.opencelium.core.connector.shared.FieldRules;

record FieldsChangeBody(Map<String, ?> fields) {

	private static final Set<String> CHANGEABLE = Set.of(FieldRules.NAME, FieldRules.DESCRIPTION,
			FieldRules.TIMEOUT_SECONDS, FieldRules.LIMITS);

	@JsonCreator(mode = JsonCreator.Mode.DELEGATING)
	FieldsChangeBody {
		Objects.requireNonNull(fields, "fields");
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

	Examined examine(ConnectorView current) {
		List<FieldError> errors = new ArrayList<>();
		String name = fields.containsKey(FieldRules.NAME) ? FieldRules.name(fields.get(FieldRules.NAME), errors)
				: current.name();
		String description = fields.containsKey(FieldRules.DESCRIPTION)
				? FieldRules.description(fields.get(FieldRules.DESCRIPTION), errors) : current.description();
		Integer timeoutSeconds = fields.containsKey(FieldRules.TIMEOUT_SECONDS)
				? FieldRules.timeoutSeconds(fields.get(FieldRules.TIMEOUT_SECONDS), errors)
				: Integer.valueOf(current.timeoutSeconds());
		ConnectorLimits limits = fields.containsKey(FieldRules.LIMITS)
				? FieldRules.limits(fields.get(FieldRules.LIMITS), errors) : current.limits();
		for (String field : fields.keySet()) {
			if (!CHANGEABLE.contains(field)) {
				errors.add(new FieldError(field, FieldProblem.UNKNOWN_FIELD));
			}
		}
		return errors.isEmpty() ? new Examined.Accepted(name, description, timeoutSeconds, limits)
				: new Examined.Refused(errors);
	}

	/** Only the number of fields: Spring writes the text of a request body to the log. */
	@Override
	public String toString() {
		return "FieldsChangeBody[fields=" + fields.size() + "]";
	}

	sealed interface Examined {

		record Accepted(String name, String description, int timeoutSeconds, @Nullable ConnectorLimits limits)
				implements Examined {

		}

		record Refused(List<FieldError> errors) implements Examined {

			public Refused {
				errors = List.copyOf(errors);
			}

		}

	}

}
