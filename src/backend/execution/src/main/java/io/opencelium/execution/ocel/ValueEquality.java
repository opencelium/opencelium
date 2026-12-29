package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.opencelium.execution.ocel.TextNumber.ExponentTooLarge;
import io.opencelium.execution.ocel.TextNumber.Found;
import io.opencelium.execution.ocel.TextNumber.NoNumber;
import io.opencelium.execution.ocel.TextNumber.TooManyDigits;

final class ValueEquality {

	private final ReadingPlace left;

	private final ReadingPlace right;

	private final CalculationMeter meter;

	ValueEquality(ReadingPlace left, ReadingPlace right, CalculationMeter meter) {
		this.left = left;
		this.right = right;
		this.meter = meter;
	}

	boolean areEqual(Object leftValue, Object rightValue) {
		if (leftValue instanceof List<?> list) {
			return rightValue instanceof List<?> other && haveEqualElements(list, other);
		}
		if (leftValue instanceof Map<?, ?> object) {
			return rightValue instanceof Map<?, ?> other && haveEqualFields(object, other);
		}
		return areEqualWithoutLevels(leftValue, rightValue);
	}

	/** Apart from {@link #areEqual}, so that the recursion uses less of the stack for each level of a value. */
	private boolean areEqualWithoutLevels(Object leftValue, Object rightValue) {
		return switch (leftValue) {
			case Number number when rightValue instanceof Number other ->
				areEqualNumbers(NumberReader.exactOf(number), other);
			case Number number when rightValue instanceof String text -> isFormOf(number, text, right);
			case String text when rightValue instanceof Number number -> isFormOf(number, text, left);
			case null, default -> Objects.equals(leftValue, rightValue);
		};
	}

	private boolean haveEqualElements(List<?> list, List<?> other) {
		if (list.size() != other.size()) {
			return false;
		}
		Iterator<?> others = other.iterator();
		for (Object element : list) {
			meter.step(left.position());
			if (!areEqual(element, others.next())) {
				return false;
			}
		}
		return true;
	}

	private boolean haveEqualFields(Map<?, ?> object, Map<?, ?> other) {
		if (object.size() != other.size()) {
			return false;
		}
		for (Map.Entry<?, ?> field : object.entrySet()) {
			meter.step(left.position());
			if (!other.containsKey(field.getKey()) || !areEqual(field.getValue(), other.get(field.getKey()))) {
				return false;
			}
		}
		return true;
	}

	private boolean isFormOf(Number number, String text, ReadingPlace placeOfTheText) {
		return switch (NumberReader.read(text, placeOfTheText, meter)) {
			case Found(BigDecimal found) -> areEqualNumbers(found, number);
			case NoNumber _, ExponentTooLarge _ -> false;
			case TooManyDigits _ -> throw FailedCalculationException.tooManyDigits(placeOfTheText);
		};
	}

	private static boolean areEqualNumbers(BigDecimal number, Number other) {
		return number.compareTo(NumberReader.exactOf(other)) == 0;
	}

}
