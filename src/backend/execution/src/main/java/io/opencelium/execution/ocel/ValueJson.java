package io.opencelium.execution.ocel;

import java.io.IOException;
import java.io.StringReader;
import java.io.Writer;
import java.math.BigDecimal;

import io.opencelium.execution.path.JsonReadCheck;
import io.opencelium.execution.path.JsonReadResult;
import io.opencelium.execution.path.RunJson;

/** The JSON library has no limit for memory and time, so the meter counts each part that it reads or writes. */
final class ValueJson {

	private ValueJson() {
	}

	static String textOf(Object value, ReadingPlace place, CalculationMeter meter) {
		CountedText text = new CountedText(place.position(), meter);
		if (!RunJson.write(value, new PartsWriter(text), number -> textOfNumber(number, place))) {
			throw FailedCalculationException.tooManyLevelsOfAValue(place);
		}
		return text.complete();
	}

	static String textOfNumber(Number number, ReadingPlace place) {
		BigDecimal exact = NumberReader.exactOf(number);
		if (hasTooManyDigits(exact)) {
			throw FailedCalculationException.tooManyDigits(place);
		}
		return exact.toPlainString();
	}

	static boolean hasTooManyDigits(BigDecimal number) {
		return digitsOf(number) > NumberReader.MAX_DIGITS;
	}

	/** Counts the digits before the text exists: the text of a number with a large exponent can fill the memory. */
	private static long digitsOf(BigDecimal number) {
		if (number.scale() > 0) {
			return Math.max(number.precision(), number.scale() + 1L);
		}
		return number.signum() == 0 ? 1 : number.precision() - (long) number.scale();
	}

	static Object valueOf(String text, ReadingPlace place, CalculationMeter meter) {
		TextWithSteps parts = new TextWithSteps(text, place.position(), meter);
		return switch (RunJson.read(parts, new CountedValue(place.position(), meter))) {
			case JsonReadResult.Value(Object value) -> value;
			case JsonReadResult.NoJson _ -> throw FailedCalculationException.otherContent(place,
					"the JSON text of 1 value, with a permitted exponent in each number");
			case JsonReadResult.TooManyLevels _ -> throw FailedCalculationException.tooManyLevelsOfAText(place);
			case JsonReadResult.TooManyDigits _ -> throw FailedCalculationException.tooManyDigits(place);
		};
	}

	private static final class PartsWriter extends Writer {

		private final CountedText text;

		PartsWriter(CountedText text) {
			this.text = text;
		}

		@Override
		public void write(char[] buffer, int offset, int length) {
			text.append(buffer, offset, length);
		}

		@Override
		public void flush() {
		}

		@Override
		public void close() {
		}

	}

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
