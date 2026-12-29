package io.opencelium.execution.node;

import java.util.Map;
import java.util.Optional;

import io.opencelium.common.invoker.BodyKind;

final class NodeBodyText {

	private NodeBodyText() {
	}

	static boolean isPossible(BodyKind format) {
		return switch (format) {
			case JSON, FORM, TEXT -> true;
			case XML, MULTIPART -> false;
		};
	}

	static Optional<String> of(BodyKind format, NodeFields fields, NodeTexts texts, NodeErrors errors,
			RequestSize size) {
		return switch (format) {
			case JSON -> texts.ofJson(fields.body());
			case FORM -> form(fields, texts, errors, size);
			case TEXT -> text(texts.given(fields.body(), NodeField.BODY), texts, errors);
			case XML, MULTIPART -> ofAnUnknownFormat(fields.body(), texts);
		};
	}

	static Optional<String> ofAnUnknownFormat(Object value, NodeTexts texts) {
		// Only for the errors of the values: the body gets no text here.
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
