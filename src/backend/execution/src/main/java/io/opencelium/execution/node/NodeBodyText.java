package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.invoker.BodyKind;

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
	 * @param texts  gives the text of each text in the body
	 * @param errors gets the errors of the value: 1 for each incorrect field of a form, else 1 for the body
	 * @param size   counts the fields of a form; another body is not counted
	 * @return the text of the body; empty for an incorrect value, for a format that a node cannot send, and for an open
	 *         JSON body or text body
	 */
	static Optional<String> of(BodyKind format, Object value, NodeTexts texts, NodeErrors errors, RequestSize size) {
		return switch (format) {
			case JSON -> texts.areOpen(value) ? Optional.empty() : texts.ofJson(value);
			case FORM -> form(value, texts, errors, size);
			case TEXT -> text(value, texts, errors);
			case XML, MULTIPART -> Optional.empty();
		};
	}

	@SuppressWarnings("unchecked")
	private static Optional<String> form(Object value, NodeTexts texts, NodeErrors errors,
			RequestSize size) {
		if (!(value instanceof Map<?, ?> fields)) {
			errors.formWithoutObject();
			return Optional.empty();
		}
		return Optional.of(TextPairs.ofForm((Map<String, ?>) fields, texts, errors, size));
	}

	private static Optional<String> text(Object value, NodeTexts texts, NodeErrors errors) {
		if (value == null || value instanceof Map || value instanceof List) {
			errors.textWithoutSingleValue();
			return Optional.empty();
		}
		return texts.areOpen(value) ? Optional.empty() : texts.of(value, NodeField.BODY);
	}

}
