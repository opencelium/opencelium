package io.opencelium.execution.ocel;

import java.io.IOException;
import java.io.StringReader;
import java.io.Writer;
import java.math.BigDecimal;

import io.opencelium.execution.path.JsonReadCheck;
import io.opencelium.execution.path.JsonReadResult;
import io.opencelium.execution.path.RunJson;

/**
 * Changes a value of a run into its JSON text, and a JSON text into its value, in the limits of 1 calculation. The JSON
 * text has no white space and only the necessary escapes. A number in it has each of its digits and no exponent, for
 * example {@code 1000} for {@code 1e3}.
 * <p>
 * The JSON library has no limit for the memory and the time. So it gets and gives each text in parts of some thousand
 * characters, and the {@link CalculationMeter} counts each part.
 */
final class ValueJson {

	private ValueJson() {
	}

	/**
	 * @param value the JSON value, as {@link ValueAnswer.Value} describes it
	 * @param place the place that reads the value
	 * @param meter counts the memory and the characters of the text
	 * @throws FailedCalculationException when the value has too many levels, when the text of a number has too many digits,
	 *                                    or above a limit of the calculation
	 */
	static String textOf(Object value, ReadingPlace place, CalculationMeter meter) {
		CountedText text = new CountedText(place.position(), meter);
		if (!RunJson.write(value, text, number -> textOfNumber(number, place))) {
			throw FailedCalculationException.tooManyLevelsOfAValue(place);
		}
		return text.complete();
	}

	/**
	 * @param number the number
	 * @param place  the place that reads the number, which can also be in a list or in an object
	 * @throws FailedCalculationException when the text has too many digits
	 */
	static String textOfNumber(Number number, ReadingPlace place) {
		BigDecimal exact = NumberReader.exactOf(number);
		if (digitsOf(exact) > NumberReader.MAX_DIGITS) {
			throw FailedCalculationException.tooManyDigits(place);
		}
		return exact.toPlainString();
	}

	/** Counts the digits of the text before it exists: the text of a number with a large exponent can fill the memory. */
	private static long digitsOf(BigDecimal number) {
		if (number.scale() > 0) {
			// The text has 1 digit or more before the point, also for a number below 1.
			return Math.max(number.precision(), number.scale() + 1L);
		}
		return number.signum() == 0 ? 1 : number.precision() - (long) number.scale();
	}

	/**
	 * Reads a JSON text by the rules of the body of a response.
	 *
	 * @param text  the text, also a text that is no JSON
	 * @param place the place that reads the text
	 * @param meter counts the memory of the value and the characters of the text
	 * @return the value, in new objects and lists
	 * @throws FailedCalculationException when the text is not exactly 1 JSON value, when it is above a limit of a body, or
	 *                                    above a limit of the calculation
	 */
	static Object valueOf(String text, ReadingPlace place, CalculationMeter meter) {
		TextWithSteps parts = new TextWithSteps(text, place.position(), meter);
		return switch (RunJson.read(parts, new CountedValue(place.position(), meter))) {
			case JsonReadResult.Value(Object value) -> value;
			// The reader does not tell a text that is no JSON from a number whose exponent the JVM cannot keep.
			case JsonReadResult.NoJson _ -> throw FailedCalculationException.otherContent(place,
					"the JSON text of 1 value, with a permitted exponent in each number");
			case JsonReadResult.TooManyLevels _ -> throw FailedCalculationException.tooManyLevelsOfAText(place);
			case JsonReadResult.TooManyDigits _ -> throw FailedCalculationException.tooManyDigits(place);
		};
	}

	/** Takes the text from the JSON writer, and counts each part before it keeps the part. */
	private static final class CountedText extends Writer {

		private final StringBuilder text = new StringBuilder();

		private final int position;

		private final CalculationMeter meter;

		CountedText(int position, CalculationMeter meter) {
			this.position = position;
			this.meter = meter;
			meter.addBytes(MemoryEstimate.ofText(0), position);
		}

		@Override
		public void write(char[] buffer, int offset, int length) {
			meter.steps(length, position);
			meter.addBytes(MemoryEstimate.ofCharacters(length), position);
			if (text.length() > RunJson.MAX_CHARACTERS - length) {
				throw FailedCalculationException.aboveMemory(position);
			}
			text.append(buffer, offset, length);
		}

		@Override
		public void flush() {
			// The text is complete after each part.
		}

		@Override
		public void close() {
			// The text has no resource.
		}

		String complete() {
			return text.toString();
		}

	}

	/** Gives the text to the JSON reader, and counts the characters of each part. */
	private static final class TextWithSteps extends StringReader {

		private final int position;

		private final CalculationMeter meter;

		TextWithSteps(String text, int position, CalculationMeter meter) {
			super(text);
			this.position = position;
			this.meter = meter;
		}

		@Override
		public int read(char[] buffer, int offset, int length) throws IOException {
			int characters = super.read(buffer, offset, length);
			if (characters > 0) {
				meter.steps(characters, position);
			}
			return characters;
		}

	}

	/** Adds up the memory of a value while the JSON reader makes it. */
	private record CountedValue(int position, CalculationMeter meter) implements JsonReadCheck {

		@Override
		public void text(int characters) {
			meter.addBytes(MemoryEstimate.ofText(characters), position);
		}

		@Override
		public void value(Object value) {
			meter.addBytes(MemoryEstimate.of(value), position);
		}

		@Override
		public void element(int elements) {
			meter.addBytes(MemoryEstimate.ofNextElement(elements), position);
		}

		@Override
		public void member(String name) {
			meter.addBytes(MemoryEstimate.ofField(name), position);
		}

	}

}
