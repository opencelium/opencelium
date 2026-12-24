package io.opencelium.execution.ocel;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;

import io.opencelium.execution.ocel.ReadingPlace.OperatorSide;

/**
 * 1 search of an operator between 2 values, for example {@code contains}. {@code contains} and {@code in} find an element
 * of a list by the rules of {@link ValueEquality}, also the element {@code null}. In each other search, {@code null} on 1
 * side finds nothing.
 * <p>
 * The search examines the type of the left value before it reads the right side, so the error of the left side is the
 * first one. It reads the right side also when the left value is {@code null}, because a missing value there and a value
 * with the secret mark are errors for each left value.
 */
final class ValueSearch {

	private final Object leftValue;

	private final OperatorSide left;

	private final Supplier<Object> rightSide;

	private final OperatorSide right;

	private final CalculationMeter meter;

	/**
	 * @param leftValue the left value, as {@link ValueAnswer.Value} describes it
	 * @param left      the side with the left value
	 * @param rightSide reads the right value; the search calls it 1 time or, after an error of the left value, not at all
	 * @param right     the side with the right value
	 * @param meter     counts each element of a list and each character that the search reads
	 */
	ValueSearch(Object leftValue, OperatorSide left, Supplier<Object> rightSide, OperatorSide right,
			CalculationMeter meter) {
		this.leftValue = leftValue;
		this.left = left;
		this.rightSide = rightSide;
		this.right = right;
		this.meter = meter;
	}

	/** Finds an element of a list, a field name of an object, or a part of a text. */
	boolean contains() {
		return switch (leftValue) {
			case List<?> list -> {
				Object value = rightSide.get();
				ValueEquality equality = new ValueEquality(left, right, meter);
				yield hasElement(list, element -> equality.areEqual(element, value));
			}
			case Map<?, ?> object -> {
				Object name = rightSide.get();
				yield name != null && object.containsKey(ValueText.of(name, right));
			}
			case null, default -> agrees("a text, a number, a list, an object or `null`", TextSearch::contains);
		};
	}

	boolean startsWith() {
		return agrees("a text, a number or `null`", TextSearch::startsWith);
	}

	boolean endsWith() {
		return agrees("a text, a number or `null`", TextSearch::endsWith);
	}

	/** Compares a text with the pattern on the right side. In a list, 1 text or number that agrees is sufficient. */
	boolean isLike() {
		if (!(leftValue instanceof List<?> list)) {
			return agrees("a text, a number, a list or `null`", TextSearch::isLike);
		}
		Object rightValue = rightSide.get();
		if (rightValue == null) {
			return false;
		}
		String pattern = ValueText.of(rightValue, right);
		return hasElement(list, element -> isTextOrNumber(element)
				&& searchIn(ValueText.of(element, left), pattern).isLike());
	}

	/** Finds the left value in the list on the right side. */
	boolean isIn() {
		Object rightValue = rightSide.get();
		if (rightValue instanceof List<?> list) {
			ValueEquality equality = new ValueEquality(left, right, meter);
			return hasElement(list, element -> equality.areEqual(leftValue, element));
		}
		if (leftValue == null || rightValue == null) {
			return false;
		}
		throw FailedCalculationException.wrongType(right, "a list or `null`", ValueType.of(rightValue));
	}

	/**
	 * Compares the 2 values as texts.
	 *
	 * @param accepted the values that the operator accepts on its left side, for the error of the type
	 */
	private boolean agrees(String accepted, Predicate<TextSearch> search) {
		if (leftValue != null && !isTextOrNumber(leftValue)) {
			throw FailedCalculationException.wrongType(left, accepted, ValueType.of(leftValue));
		}
		Object rightValue = rightSide.get();
		return leftValue != null && rightValue != null
				&& search.test(searchIn(ValueText.of(leftValue, left), ValueText.of(rightValue, right)));
	}

	private boolean hasElement(List<?> list, Predicate<Object> isFound) {
		for (Object element : list) {
			meter.step(left.position());
			if (isFound.test(element)) {
				return true;
			}
		}
		return false;
	}

	private TextSearch searchIn(String text, String part) {
		return new TextSearch(text, part, meter, left.position());
	}

	private static boolean isTextOrNumber(Object value) {
		return value instanceof String || value instanceof Number;
	}

}
