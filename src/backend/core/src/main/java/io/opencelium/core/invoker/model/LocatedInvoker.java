package io.opencelium.core.invoker.model;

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
 * @param origins the element of each record of the model, and of the element {@code operations}, found by the identity
 *                of the record or of {@link #OPERATIONS}; the model builder gives up the map
 */
public record LocatedInvoker(Invoker invoker, Map<Object, XmlElement> origins) {

	/**
	 * The part that stands for the element {@code operations}. The model has no record for that element: its attribute
	 * and its children are components of the invoker, so a rule that reports the attribute names this part. The list
	 * of the operations cannot be the part: an empty list can be 1 object that all empty lists share.
	 */
	public static final Object OPERATIONS = new Object();

	public LocatedInvoker {
		origins = Collections.unmodifiableMap(origins);
	}

	/** The text shows only the number of parts: the model holds the values of the file, which can be credentials. */
	@Override
	public String toString() {
		return "LocatedInvoker[parts=" + origins.size() + "]";
	}

	/**
	 * @param part a record of the invoker model, or {@link #OPERATIONS}
	 * @return the element that the part comes from
	 * @throws IllegalArgumentException when the part is not a part of this model
	 */
	public XmlElement originOf(Object part) {
		XmlElement origin = origins.get(part);
		if (origin == null) {
			throw new IllegalArgumentException("The part is not a part of the invoker model.");
		}
		return origin;
	}

}
