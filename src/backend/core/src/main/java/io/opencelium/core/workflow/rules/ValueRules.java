package io.opencelium.core.workflow.rules;

import java.util.Optional;
import java.util.function.BiConsumer;

/**
 * The rules that many fields of a workflow share: the JSON type of a value, and the length of a text. A JSON
 * {@code null} is a value of another type than a text, an object and a list.
 */
final class ValueRules {

	private ValueRules() {
	}

	/** The rule of a field that permits each text, also an empty one. */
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

	/** @return the text of the value; empty for a value of another type, which gets an error */
	static Optional<String> text(JsonPart value, Findings errors) {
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
