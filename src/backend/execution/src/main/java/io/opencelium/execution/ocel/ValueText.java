package io.opencelium.execution.ocel;

import io.opencelium.execution.ocel.ReadingPlace.FunctionArgument;

final class ValueText {

	private ValueText() {
	}

	static String of(Object value, ReadingPlace place) {
		return switch (value) {
			case String text -> text;
			case Number number -> ValueJson.textOfNumber(number, place);
			case null, default ->
				throw FailedCalculationException.wrongType(place, acceptedAt(place), ValueType.of(value));
		};
	}

	private static String acceptedAt(ReadingPlace place) {
		return place instanceof FunctionArgument ? "a text or a number" : "a text, a number or `null`";
	}

	static String ofEachType(Object value, ReadingPlace place, CalculationMeter meter) {
		return switch (value) {
			case null -> throw FailedCalculationException.wrongType(place, "a value other than `null`", ValueType.NULL);
			case String text -> text;
			default -> ValueJson.textOf(value, place, meter);
		};
	}

}
