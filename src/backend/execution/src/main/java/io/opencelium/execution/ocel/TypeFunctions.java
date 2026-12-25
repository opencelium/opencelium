package io.opencelium.execution.ocel;

import java.math.BigDecimal;

import io.opencelium.execution.ocel.ReadingPlace.FunctionArgument;

/**
 * The rules of the functions that give a value another type. The rules for a text and for a JSON text are apart, because
 * other parts of a calculation use them too. Each method for a function is a
 * {@link SingleArgumentRule}.
 */
final class TypeFunctions {

	private static final String TRUTH_VALUES = "`true`, `false`, 1 and 0";

	private TypeFunctions() {
	}

	/** Accepts a number, and a text with the JSON form of a number. The number keeps each digit. */
	static Object number(Object argument, FunctionArgument place, CalculationMeter meter) {
		BigDecimal number = NumberReader.numberOf(argument, place, meter);
		meter.addBytes(MemoryEstimate.of(number), place.position());
		return number;
	}

	/**
	 * Accepts {@code true}, {@code false}, 1 and 0, also in a text. A number counts by its value, so 1.0 is 1. A text must
	 * have exactly 1 of the 4 forms.
	 */
	static Object truthValue(Object argument, FunctionArgument place, CalculationMeter meter) {
		return switch (argument) {
			case Boolean truth -> truth;
			case Number number -> truthValueOf(NumberReader.exactOf(number), place);
			case String text -> switch (text) {
				case "true", "1" -> true;
				case "false", "0" -> false;
				default -> throw FailedCalculationException.otherContent(place, TRUTH_VALUES);
			};
			case null, default ->
				throw FailedCalculationException.wrongType(place, TRUTH_VALUES, ValueType.of(argument));
		};
	}

	private static boolean truthValueOf(BigDecimal number, FunctionArgument place) {
		if (number.signum() == 0) {
			return false;
		}
		if (number.compareTo(BigDecimal.ONE) == 0) {
			return true;
		}
		throw FailedCalculationException.otherContent(place, TRUTH_VALUES);
	}

	/** Reads a JSON text. It also accepts a number, as each function that reads a text. */
	static Object valueOfJson(Object argument, FunctionArgument place, CalculationMeter meter) {
		return ValueJson.valueOf(ValueText.of(argument, place), place, meter);
	}

}
