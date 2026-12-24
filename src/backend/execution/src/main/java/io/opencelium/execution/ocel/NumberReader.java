package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.opencelium.execution.ocel.ReadingPlace.OperatorSide;
import io.opencelium.execution.ocel.TextNumber.ExponentTooLarge;
import io.opencelium.execution.ocel.TextNumber.Found;
import io.opencelium.execution.ocel.TextNumber.NoNumber;
import io.opencelium.execution.ocel.TextNumber.TooManyDigits;

/**
 * Reads the exact number of a value of a run. A text gives a number only when the full text has the JSON form of a
 * number.
 */
final class NumberReader {

	/**
	 * The most digits of a number in a text: before the point, after it and in the exponent together. The time to read a
	 * longer one grows much faster than its digits, and nothing can stop the read. The text of a number has this limit too.
	 */
	static final int MAX_DIGITS = 1_000;

	/**
	 * The JSON form of a number, with a group for the digits before the point, for the digits after it and for the digits
	 * of the exponent. No part gives a character back after its match, so the time is linear to the length of the text.
	 */
	private static final Pattern JSON_NUMBER = Pattern
		.compile("-?(0|[1-9][0-9]*+)(?:\\.([0-9]++))?+(?:[eE][+-]?([0-9]++))?+");

	private NumberReader() {
	}

	/**
	 * Reads a value for an operator that compares 2 numbers.
	 *
	 * @param value the JSON value, as {@link ValueAnswer.Value} describes it
	 * @param side  the side of the operator with the value
	 * @param meter counts the characters that the read of a text reads
	 * @throws FailedCalculationException when the value is no number and no text with a number, or when its text has too
	 *                                    many digits
	 */
	static BigDecimal numberOf(Object value, OperatorSide side, CalculationMeter meter) {
		return switch (value) {
			case Number number -> exactOf(number);
			case String text -> switch (read(text, side, meter)) {
				case Found(BigDecimal number) -> number;
				case NoNumber _ -> throw FailedCalculationException.textWithoutNumber(side);
				case ExponentTooLarge _ -> throw FailedCalculationException.exponentTooLarge(side);
				case TooManyDigits _ -> throw FailedCalculationException.tooManyDigits(side);
			};
			case null, default -> throw FailedCalculationException.noNumber(side, ValueType.of(value));
		};
	}

	/** @return the number with each of its digits; a run gives numbers of different Java types */
	static BigDecimal exactOf(Number number) {
		return switch (number) {
			case BigDecimal decimal -> decimal;
			// Without its text: to make and to read the text of a number with very many digits needs much time.
			case BigInteger integer -> new BigDecimal(integer);
			default -> new BigDecimal(number.toString());
		};
	}

	/**
	 * Reads the number in a text. The count of the digits comes before the read of the number, which it limits.
	 *
	 * @param place the place that reads the text, for the error of the time limit in a large text
	 * @param meter counts each character that the search for the form of a number reads
	 */
	static TextNumber read(String text, ReadingPlace place, CalculationMeter meter) {
		Matcher form = JSON_NUMBER.matcher(meter.withSteps(text, place.position()));
		if (!form.matches()) {
			return new NoNumber();
		}
		if (digitsOf(form) > MAX_DIGITS) {
			return new TooManyDigits();
		}
		try {
			return new Found(new BigDecimal(text));
		}
		catch (NumberFormatException refused) {
			// The text has the correct form, so only its exponent can be the cause.
			return new ExponentTooLarge();
		}
	}

	private static int digitsOf(Matcher form) {
		int digits = 0;
		for (int group = 1; group <= form.groupCount(); group++) {
			// The start and the end of a group without a match are equal too.
			digits += form.end(group) - form.start(group);
		}
		return digits;
	}

}
