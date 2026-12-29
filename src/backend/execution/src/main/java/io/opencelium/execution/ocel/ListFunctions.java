package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.execution.ocel.ReadingPlace.ArgumentElement;
import io.opencelium.execution.ocel.ReadingPlace.FunctionArgument;

final class ListFunctions {

	private static final String KEY = "key";

	private static final String VALUE = "value";

	private ListFunctions() {
	}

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

	static Object first(Object argument, FunctionArgument place, CalculationMeter meter) {
		return firstOf(listOf(argument, place), place, meter);
	}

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

	static Object unique(Object argument, FunctionArgument place, CalculationMeter meter) {
		CountedList<Object> unique = new CountedList<>(place.position(), meter);
		// The values can have many texts with 1 hash code. The table stays fast then, because texts have an order.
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

	static Object sum(Object argument, FunctionArgument place, CalculationMeter meter) {
		ArgumentElement placeOfAnElement = new ArgumentElement(place);
		BigDecimal sum = BigDecimal.ZERO;
		for (Object element : listOf(argument, place)) {
			meter.step(place.position());
			BigDecimal number = NumberReader.numberOf(element, placeOfAnElement, meter);
			// Also for each element and not only for the sum: the sum of a very large and a very small number can fill
			// the memory.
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

	static List<?> listOf(Object argument, FunctionArgument place) {
		if (argument instanceof List<?> list) {
			return list;
		}
		throw FailedCalculationException.wrongType(place, "a list", ValueType.of(argument));
	}

}
