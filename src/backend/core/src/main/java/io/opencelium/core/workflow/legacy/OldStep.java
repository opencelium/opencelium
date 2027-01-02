package io.opencelium.core.workflow.legacy;

import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/// 1 method, IF or LOOP of an old template file. `connectorId` and `invoker` are those of the connector of a method,
/// and `steps` are the steps in an IF or a LOOP.
record OldStep(Kind kind, Map<?, ?> fields, @Nullable Object connectorId, @Nullable Object invoker,
		List<OldStep> steps) {

	enum Kind {

		OPERATION, REQUEST, WEBHOOK, UNKNOWN_METHOD, IF, LOOP, UNKNOWN_OPERATOR

	}

	OldStep {
		steps = List.copyOf(steps);
	}

	/// The old request of a method, empty without one.
	Map<?, ?> request() {
		return fields.get("request") instanceof Map<?, ?> request ? request : Map.of();
	}

	String name() {
		return fields.get("name") instanceof String name ? name : "";
	}

	String title() {
		return fields.get("label") instanceof String label && !label.isEmpty() ? label : name();
	}

	@Nullable String color() {
		return fields.get("color") instanceof String color ? color : null;
	}

	/// The letter that a reference in a LOOP can use as an index.
	@Nullable String iterator() {
		return fields.get("iterator") instanceof String iterator ? iterator : null;
	}

	boolean answersXml() {
		return fields.get("response") instanceof Map<?, ?> response
				&& response.get("success") instanceof Map<?, ?> success
				&& success.get("body") instanceof Map<?, ?> body && isXml(body);
	}

	static boolean isXml(Map<?, ?> body) {
		return "xml".equals(body.get("format"));
	}

	/// The condition of an IF, or what a LOOP goes through. Null for a value in another form.
	@Nullable String expression() {
		return rawExpression() instanceof String expression ? expression : null;
	}

	/// The expression in the form of the file.
	@Nullable Object rawExpression() {
		return fields.get("expression");
	}

	OldStep holding(List<OldStep> inner) {
		return new OldStep(kind, fields, connectorId, invoker, inner);
	}

	/// Without a value of the file: a log line can show the text of a record.
	@Override
	public String toString() {
		return "OldStep[kind=" + kind + "]";
	}

}
