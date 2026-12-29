package io.opencelium.execution.ocel;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;

import io.opencelium.execution.ocel.ReadingPlace.OperatorSide;

final class ValueSearch {

	private final Object leftValue;

	private final OperatorSide left;

	/** Read after the left type, whose error comes first, but also for {@code null} on the left: it can be an error. */
	private final Supplier<Object> rightSide;

	private final OperatorSide right;

	private final CalculationMeter meter;

	ValueSearch(Object leftValue, OperatorSide left, Supplier<Object> rightSide, OperatorSide right,
			CalculationMeter meter) {
		this.leftValue = leftValue;
		this.left = left;
		this.rightSide = rightSide;
		this.right = right;
		this.meter = meter;
	}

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
