package io.opencelium.execution.node;

import java.util.Map;
import java.util.Optional;

import io.opencelium.common.invoker.BodyKind;

/** Writes the body of a node from its value, in the format of the body. */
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
	 * @param fields the fields of the node with the body
	 * @param texts  gives the values of the body and the text of each text in it
	 * @param errors gets the errors of the value: 1 for each incorrect field of a form, else 1 for the body
	 * @param size   counts the fields of a form; another body is not counted
	 * @return the text of the body; empty for an incorrect value, for a format that a node cannot send, and for an open
	 *         JSON body or text body
	 */
	static Optional<String> of(BodyKind format, NodeFields fields, NodeTexts texts, NodeErrors errors,
			RequestSize size) {
		return switch (format) {
			case JSON -> texts.ofJson(fields.body());
			case FORM -> form(fields, texts, errors, size);
			case TEXT -> text(texts.given(fields.body(), NodeField.BODY), texts, errors);
			case XML, MULTIPART -> ofAnUnknownFormat(fields.body(), texts);
		};
	}

	/**
	 * Finds the errors of the values in a body whose format is not known or not possible.
	 *
	 * @return no text
	 */
	static Optional<String> ofAnUnknownFormat(Object value, NodeTexts texts) {
		texts.givenAtEachDepth(value);
		return Optional.empty();
	}

	@SuppressWarnings("unchecked")
	private static Optional<String> form(NodeFields fields, NodeTexts texts, NodeErrors errors, RequestSize size) {
		Object value = texts.given(fields.bodyOfAForm(), NodeField.BODY);
		if (value instanceof OpenValue) {
			return Optional.empty();
		}
		if (!(RunValue.opened(value) instanceof Map<?, ?> object)) {
			errors.formWithoutObject();
			return Optional.empty();
		}
		return Optional.of(TextPairs.ofForm((Map<String, ?>) object, fields::formField, texts, errors, size));
	}

	private static Optional<String> text(Object value, NodeTexts texts, NodeErrors errors) {
		if (value == null || RunValue.isObjectOrList(value)) {
			errors.textWithoutSingleValue();
			return Optional.empty();
		}
		return texts.of(value, NodeField.BODY);
	}

}
