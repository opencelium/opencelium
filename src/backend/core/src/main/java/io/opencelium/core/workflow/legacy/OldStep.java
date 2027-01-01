package io.opencelium.core.workflow.legacy;

import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/// 1 method, IF or LOOP of an old template file. `connectorId` and `invoker` are those of the connector of a method,
/// and `steps` are the steps in an IF or a LOOP.
record OldStep(Kind kind, Map<?, ?> fields, @Nullable Object connectorId, @Nullable Object invoker,
		List<OldStep> steps) {

	private static final String FOR = "for ";

	enum Kind {

		OPERATION, REQUEST, WEBHOOK, UNKNOWN_METHOD, IF, LOOP, UNKNOWN_OPERATOR

	}

	OldStep {
		steps = List.copyOf(steps);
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

	/// The text after `for` in the expression of a LOOP, or null when the step is no `for` LOOP.
	@Nullable String listOfAForLoop() {
		return kind == Kind.LOOP && fields.get("expression") instanceof String expression
				&& expression.startsWith(FOR) ? expression.substring(FOR.length()) : null;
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
