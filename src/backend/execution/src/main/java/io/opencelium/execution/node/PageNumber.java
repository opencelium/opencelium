package io.opencelium.execution.node;

import java.util.Optional;
import java.util.OptionalLong;

import io.opencelium.execution.paging.WholeNumber;

/**
 * The value of the target of a pagination in the request of 1 page.
 *
 * @param number the value
 * @param text   {@code true} when the start value of the list is a text, so that the value of each page is a text too
 */
record PageNumber(long number, boolean text) {

	/** The most digits of a start value. */
	static final int MAX_DIGITS = 15;

	private static final long MAX_START = 999_999_999_999_999L;

	/**
	 * Reads the start value of a list.
	 *
	 * @param value  the JSON value of the target
	 * @param field  the field of the target
	 * @param texts  gives the text with the values of its placeholders
	 * @param errors gets the error of the field
	 * @return the value of the first page; empty for an incorrect start value, and for one that only a send can give
	 */
	static Optional<PageNumber> ofStart(Object value, NodeField field, NodeTexts texts, NodeErrors errors) {
		if (texts.areOpen(value)) {
			return Optional.empty();
		}
		return switch (value) {
			case String text -> texts.of(text, field).flatMap(digits -> ofText(digits, field, errors));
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

	/** @return the value of the next page, in the JSON type of this one */
	PageNumber next(long nextNumber) {
		return new PageNumber(nextNumber, text);
	}

	/** @return the value as the request has it: digits only, as a number or as a text */
	Object json() {
		return text ? Long.toString(number) : (Object) number;
	}

}
