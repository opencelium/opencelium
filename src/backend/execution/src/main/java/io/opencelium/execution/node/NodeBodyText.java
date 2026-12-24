package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.invoker.BodyKind;
import io.opencelium.execution.path.RunJson;

/** Writes the body of a node from its JSON value, in the format of the body. */
final class NodeBodyText {

	private NodeBodyText() {
	}

	/** @return {@code true} for a format that a node can send */
	static boolean isPossible(BodyKind format) {
		return switch (format) {
			case JSON, FORM, TEXT -> true;
			case XML, MULTIPART -> false;
		};
	}

	/**
	 * @param format the format of the body
	 * @param value  the JSON value of the body
	 * @param errors gets the errors of the value: 1 for each incorrect field of a form, else 1 for the body
	 * @param size   counts the fields of a form; another body is not counted
	 * @return the text of the body; empty for an incorrect value, and for a format that a node cannot send
	 */
	static Optional<String> of(BodyKind format, Object value, NodeErrors errors, RequestSize size) {
		return switch (format) {
			case JSON -> json(value, errors);
			case FORM -> form(value, errors, size);
			case TEXT -> text(value, errors);
			case XML, MULTIPART -> Optional.empty();
		};
	}

	private static Optional<String> json(Object value, NodeErrors errors) {
		Optional<String> text = RunJson.textOf(value);
		if (text.isEmpty()) {
			errors.tooManyLevels();
		}
		return text;
	}

	@SuppressWarnings("unchecked")
	private static Optional<String> form(Object value, NodeErrors errors, RequestSize size) {
		if (!(value instanceof Map<?, ?> fields)) {
			errors.formWithoutObject();
			return Optional.empty();
		}
		return Optional.of(TextPairs.ofForm((Map<String, ?>) fields, errors, size));
	}

	private static Optional<String> text(Object value, NodeErrors errors) {
		if (value == null || value instanceof Map || value instanceof List) {
			errors.textWithoutSingleValue();
			return Optional.empty();
		}
		return ValueText.of(value, NodeField.BODY, errors);
	}

}
