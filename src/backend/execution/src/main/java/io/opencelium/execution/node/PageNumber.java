package io.opencelium.execution.node;

import java.util.Optional;
import java.util.OptionalLong;

import io.opencelium.execution.paging.WholeNumber;

record PageNumber(long number, boolean text) {

	static final int MAX_DIGITS = 15;

	private static final long MAX_START = 999_999_999_999_999L;

	static Optional<PageNumber> ofStart(Object value, NodeField field, NodeTexts texts, NodeErrors errors) {
		return switch (value) {
			case OpenValue _ -> Optional.empty();
			case String _, RunText _, RunValue(String _) ->
				texts.of(value, field).flatMap(digits -> ofText(digits, field, errors));
			case Number number -> examined(WholeNumber.of(number), false, field, errors);
			case null, default -> {
				errors.startValueOfAnotherType(field);
				yield Optional.empty();
			}
		};
	}

	private static Optional<PageNumber> ofText(String text, NodeField field, NodeErrors errors) {
		return examined(text.length() > MAX_DIGITS ? OptionalLong.empty() : WholeNumber.of(text), true, field, errors);
	}

	private static Optional<PageNumber> examined(OptionalLong found, boolean text, NodeField field, NodeErrors errors) {
		if (found.isEmpty() || found.getAsLong() > MAX_START) {
			errors.incorrectStartValue(field);
			return Optional.empty();
		}
		return Optional.of(new PageNumber(found.getAsLong(), text));
	}

	Object json() {
		return text ? Long.toString(number) : (Object) number;
	}

}
