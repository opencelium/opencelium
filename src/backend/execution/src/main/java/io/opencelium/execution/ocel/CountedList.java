package io.opencelium.execution.ocel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class CountedList<T> {

	private final List<T> elements = new ArrayList<>();

	private final int position;

	private final CalculationMeter meter;

	CountedList(int position, CalculationMeter meter) {
		this.position = position;
		this.meter = meter;
		meter.addBytes(MemoryEstimate.ofList(0), position);
	}

	void add(T element) {
		meter.addBytes(MemoryEstimate.ofNextElement(elements.size()), position);
		elements.add(element);
	}

	List<T> complete() {
		return Collections.unmodifiableList(elements);
	}

}
