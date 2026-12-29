package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.opencelium.execution.ocel.TextNumber.ExponentTooLarge;
import io.opencelium.execution.ocel.TextNumber.Found;
import io.opencelium.execution.ocel.TextNumber.NoNumber;
import io.opencelium.execution.ocel.TextNumber.TooManyDigits;

final class NumberReader {

	/** The time to read a longer number grows much faster than its digits, and nothing can stop the read. */
	static final int MAX_DIGITS = 1_000;

	/** No part gives a character back after its match, so the time is linear to the length of the text. */
	private static final Pattern JSON_NUMBER = Pattern
		.compile("-?(0|[1-9][0-9]*+)(?:\\.([0-9]++))?+(?:[eE][+-]?([0-9]++))?+");

	private NumberReader() {
	}

	static BigDecimal numberOf(Object value, ReadingPlace place, CalculationMeter meter) {
		return switch (value) {
			case Number number -> exactOf(number);
			case String text -> switch (read(text, place, meter)) {
				case Found(BigDecimal number) -> number;
				case NoNumber _ -> throw FailedCalculationException.textWithoutNumber(place);
				case ExponentTooLarge _ -> throw FailedCalculationException.exponentTooLarge(place);
				case TooManyDigits _ -> throw FailedCalculationException.tooManyDigits(place);
			};
			case null, default -> throw FailedCalculationException.noNumber(place, ValueType.of(value));
		};
	}

	static BigDecimal exactOf(Number number) {
		return switch (number) {
			case BigDecimal decimal -> decimal;
			// Without its text: to make and to read the text of a number with very many digits needs much time.
			case BigInteger integer -> new BigDecimal(integer);
			default -> new BigDecimal(number.toString());
		};
	}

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
			return new ExponentTooLarge();
		}
	}

	private static int digitsOf(Matcher form) {
		int digits = 0;
		for (int group = 1; group <= form.groupCount(); group++) {
			digits += form.end(group) - form.start(group);
		}
		return digits;
	}

}
