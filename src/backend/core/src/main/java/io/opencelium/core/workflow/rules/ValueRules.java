package io.opencelium.core.workflow.rules;

import java.util.Optional;
import java.util.function.BiConsumer;

import io.opencelium.core.tenant.json.StoredJson;

/**
 * The rules that many fields of a workflow share: the JSON type of a value, and the characters and the length of a
 * text. A JSON {@code null} is a value of another type than a text, an object and a list.
 */
final class ValueRules {

	private ValueRules() {
	}

	/** The rule of a field that permits each text that the database keeps as it is, also an empty one. */
	static void anyText(JsonPart value, Findings errors) {
		text(value, errors);
	}

	/** @return the rule of a field with a text of at most the number of characters */
	static BiConsumer<JsonPart, Findings> textOfAtMost(int maxLength) {
		return (value, errors) -> text(value, errors).filter(text -> length(text) > maxLength)
			.ifPresent(_ -> errors.add(value, CheckCode.OUTSIDE_LIMITS));
	}

	/** @return the rule of a field with an object, which the given rule then examines */
	static BiConsumer<JsonPart, Findings> object(BiConsumer<JsonPart, Findings> rule) {
		return (value, errors) -> {
			if (value.isObject()) {
				rule.accept(value, errors);
			}
			else {
				errors.add(value, CheckCode.WRONG_TYPE);
			}
		};
	}

	/** The rule of a field that permits each list, also an empty one. It does not examine the elements. */
	static void anyList(JsonPart value, Findings errors) {
		if (!value.isList()) {
			errors.add(value, CheckCode.WRONG_TYPE);
		}
	}

	/** @return the rule of a field with a list, which the given rule then examines */
	static BiConsumer<JsonPart, Findings> list(BiConsumer<JsonPart, Findings> rule) {
		return (value, errors) -> {
			if (value.isList()) {
				rule.accept(value, errors);
			}
			else {
				errors.add(value, CheckCode.WRONG_TYPE);
			}
		};
	}

	/**
	 * A text that the database keeps as it is: a text with half of a surrogate pair is an invalid value.
	 *
	 * @return the text of the value; empty for a value of another type and for a text that the database changes, which
	 *         each get 1 error
	 */
	static Optional<String> text(JsonPart value, Findings errors) {
		Optional<String> text = textType(value, errors);
		if (text.isPresent() && !StoredJson.keepsText(text.get())) {
			errors.add(value, CheckCode.INVALID_VALUE);
			return Optional.empty();
		}
		return text;
	}

	/**
	 * Only the JSON type, for a text whose characters another rule examines.
	 *
	 * @return the text of the value; empty for a value of another type, which gets an error
	 */
	static Optional<String> textType(JsonPart value, Findings errors) {
		if (value.value() instanceof String text) {
			return Optional.of(text);
		}
		errors.add(value, CheckCode.WRONG_TYPE);
		return Optional.empty();
	}

	/** @return the number of characters; a character is a Unicode code point */
	static int length(String text) {
		return text.codePointCount(0, text.length());
	}

}
