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

/**
 * Tells if 2 JSON values are equal. Numbers are exact, and a number is equal to a text with its JSON form. 2 texts are
 * equal only with the same characters. The same rules apply to the elements of 2 lists and to the fields of 2 objects.
 * Other values of different types are not equal.
 * <p>
 * The comparison calls itself for each level of the values. The levels of a value of a run have a limit, so it does not
 * fill the stack of the thread.
 */
final class ValueEquality {

	private final ReadingPlace left;

	private final ReadingPlace right;

	private final CalculationMeter meter;

	/**
	 * @param left  the place that reads the left value, for an error of a text in this value
	 * @param right the place that reads the right value
	 * @param meter counts each element, each field and each character of a number that the comparison reads
	 */
	ValueEquality(ReadingPlace left, ReadingPlace right, CalculationMeter meter) {
		this.left = left;
		this.right = right;
		this.meter = meter;
	}

	/**
	 * Compares 2 values as {@link ValueAnswer.Value} describes them. It stops at the first difference.
	 *
	 * @throws FailedCalculationException when it compares a number with a text that is a number with too many digits, or
	 *                                    when the time of the calculation ends
	 */
	boolean areEqual(Object leftValue, Object rightValue) {
		if (leftValue instanceof List<?> list) {
			return rightValue instanceof List<?> other && haveEqualElements(list, other);
		}
		if (leftValue instanceof Map<?, ?> object) {
			return rightValue instanceof Map<?, ?> other && haveEqualFields(object, other);
		}
		return areEqualWithoutLevels(leftValue, rightValue);
	}

	/** The left value is no list and no object. The method is apart, so that a level of a value uses less of the stack. */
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

	/** The order of the fields is of no importance. A field with {@code null} is not the same as no field. */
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

	/** Compares the values: for {@link BigDecimal#equals}, 1 and 1.0 are different. */
	private static boolean areEqualNumbers(BigDecimal number, Number other) {
		return number.compareTo(NumberReader.exactOf(other)) == 0;
	}

}
