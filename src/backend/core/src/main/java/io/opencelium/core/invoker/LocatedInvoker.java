package io.opencelium.core.invoker;

import java.util.Collections;
import java.util.Map;

import io.opencelium.common.invoker.Invoker;

/**
 * The invoker model of a file with the element that each of its parts comes from. The model holds no position, so a
 * rule names a part, and the element gives the line and, with the tree, the element path of the part.
 * <p>
 * The parts are records, which are equal when their components are equal, so the origins are found by the identity of
 * the part: 2 equal headers in 2 places are 2 parts.
 *
 * @param invoker the invoker model
 * @param origins the element of each record of the model, found by the identity of the record; the model builder
 *                gives up the map
 */
record LocatedInvoker(Invoker invoker, Map<Object, XmlElement> origins) {

	LocatedInvoker {
		origins = Collections.unmodifiableMap(origins);
	}

	/** The text shows only the number of parts: the model holds the values of the file, which can be credentials. */
	@Override
	public String toString() {
		return "LocatedInvoker[parts=" + origins.size() + "]";
	}

	/**
	 * @param part a record of the invoker model
	 * @return the element that the part comes from
	 * @throws IllegalArgumentException when the part is not a part of this model
	 */
	XmlElement originOf(Object part) {
		XmlElement origin = origins.get(part);
		if (origin == null) {
			throw new IllegalArgumentException("The part is not a part of the invoker model.");
		}
		return origin;
	}

}
