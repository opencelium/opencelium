package io.opencelium.execution.ocel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Makes 1 list from its elements, in the memory limit of 1 calculation. The {@link CalculationMeter} counts the place of
 * each element before the list keeps it. An element can be a value that the calculation read before, so the memory of a
 * new element is a count of its own.
 *
 * @param <T> the type of the elements
 */
final class CountedList<T> {

	private final List<T> elements = new ArrayList<>();

	private final int position;

	private final CalculationMeter meter;

	/** @param position the start of the part of the expression that makes the list, for an error */
	CountedList(int position, CalculationMeter meter) {
		this.position = position;
		this.meter = meter;
		meter.addBytes(MemoryEstimate.ofList(0), position);
	}

	/** @param element the next element, which can be {@code null} */
	void add(T element) {
		meter.addBytes(MemoryEstimate.ofNextElement(elements.size()), position);
		elements.add(element);
	}

	/** @return the list with all elements, which refuses a change */
	List<T> complete() {
		return Collections.unmodifiableList(elements);
	}

}
