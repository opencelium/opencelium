package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.execution.ocel.ReadingPlace.ArgumentElement;
import io.opencelium.execution.ocel.ReadingPlace.FunctionArgument;

/**
 * The rules of the functions that read a list, and of {@code entries}, which gives a list from an object. A new list has
 * the elements of the old one and not a copy of them. Each method for a function is a {@link SingleArgumentRule}.
 */
final class ListFunctions {

	/** The names of the fields that {@code entries} gives for each field of an object. */
	private static final String KEY = "key";

	private static final String VALUE = "value";

	private ListFunctions() {
	}

	/** Counts the elements of a list, and the UTF-16 units of a text, as JavaScript does. */
	static Object length(Object argument, FunctionArgument place, CalculationMeter meter) {
		Integer length = switch (argument) {
			case List<?> list -> list.size();
			case String _, Number _ -> ValueText.of(argument, place).length();
			case null, default ->
				throw FailedCalculationException.wrongType(place, "a text, a number or a list", ValueType.of(argument));
		};
		meter.addBytes(MemoryEstimate.of(length), place.position());
		return length;
	}

	/** Gives the first element that is not {@code null}, or {@code null} without such an element. */
	static Object first(Object argument, FunctionArgument place, CalculationMeter meter) {
		return firstOf(listOf(argument, place), place, meter);
	}

	/** Gives the last element that is not {@code null}, or {@code null} without such an element. */
	static Object last(Object argument, FunctionArgument place, CalculationMeter meter) {
		return firstOf(listOf(argument, place).reversed(), place, meter);
	}

	private static Object firstOf(List<?> list, FunctionArgument place, CalculationMeter meter) {
		for (Object element : list) {
			meter.step(place.position());
			if (element != null) {
				return element;
			}
		}
		return null;
	}

	/** Gives each element that is not {@code null}. */
	static Object compact(Object argument, FunctionArgument place, CalculationMeter meter) {
		CountedList<Object> compact = new CountedList<>(place.position(), meter);
		for (Object element : listOf(argument, place)) {
			meter.step(place.position());
			if (element != null) {
				compact.add(element);
			}
		}
		return compact.complete();
	}

	/**
	 * Gives the first of equal elements. A table of the {@link EqualityForm} of each element finds an equal one without a
	 * comparison with each element before. The table sorts texts with the same hash code, so also a list with only such
	 * texts needs few comparisons.
	 */
	static Object unique(Object argument, FunctionArgument place, CalculationMeter meter) {
		CountedList<Object> unique = new CountedList<>(place.position(), meter);
		Set<String> forms = new HashSet<>();
		for (Object element : listOf(argument, place)) {
			meter.step(place.position());
			if (forms.add(EqualityForm.of(element, place.position(), meter))) {
				meter.addBytes(MemoryEstimate.ofPlaceInATable(), place.position());
				unique.add(element);
			}
		}
		return unique.complete();
	}

	/** Gives the elements of each list in the list. An element that is no list stays the same. */
	static Object flatten(Object argument, FunctionArgument place, CalculationMeter meter) {
		CountedList<Object> flat = new CountedList<>(place.position(), meter);
		for (Object element : listOf(argument, place)) {
			meter.step(place.position());
			if (element instanceof List<?> inner) {
				for (Object innerElement : inner) {
					meter.step(place.position());
					flat.add(innerElement);
				}
			}
			else {
				flat.add(element);
			}
		}
		return flat.complete();
	}

	/**
	 * Gives the exact sum of the numbers. An element can also be a text with a number.
	 * <p>
	 * The sum of a very large and a very small number can fill the memory. So each element has the limit of the digits too,
	 * and no sum on the way to the result can then have many more digits.
	 */
	static Object sum(Object argument, FunctionArgument place, CalculationMeter meter) {
		ArgumentElement placeOfAnElement = new ArgumentElement(place);
		BigDecimal sum = BigDecimal.ZERO;
		for (Object element : listOf(argument, place)) {
			meter.step(place.position());
			BigDecimal number = NumberReader.numberOf(element, placeOfAnElement, meter);
			if (ValueJson.hasTooManyDigits(number)) {
				throw FailedCalculationException.tooManyDigits(placeOfAnElement);
			}
			sum = sum.add(number);
		}
		if (ValueJson.hasTooManyDigits(sum)) {
			throw FailedCalculationException.tooManyDigitsOfTheResult(place);
		}
		meter.addBytes(MemoryEstimate.of(sum), place.position());
		return sum;
	}

	/** Gives an object with the name and the value of each field, in the order of the fields. */
	static Object entries(Object argument, FunctionArgument place, CalculationMeter meter) {
		if (!(argument instanceof Map<?, ?> object)) {
			throw FailedCalculationException.wrongType(place, "an object", ValueType.of(argument));
		}
		CountedList<Object> entries = new CountedList<>(place.position(), meter);
		for (Map.Entry<?, ?> field : object.entrySet()) {
			meter.step(place.position());
			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put(KEY, field.getKey());
			entry.put(VALUE, field.getValue());
			meter.addBytes(MemoryEstimate.of(entry), place.position());
			entries.add(entry);
		}
		return entries.complete();
	}

	/**
	 * Reads the list for a function that accepts only a list.
	 *
	 * @throws FailedCalculationException when the argument has another type
	 */
	static List<?> listOf(Object argument, FunctionArgument place) {
		if (argument instanceof List<?> list) {
			return list;
		}
		throw FailedCalculationException.wrongType(place, "a list", ValueType.of(argument));
	}

}
