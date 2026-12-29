package io.opencelium.core.invoker.model;

import java.util.Collections;
import java.util.Map;

import io.opencelium.common.invoker.Invoker;

/**
 * The origins must be an {@code IdentityHashMap}: records are equal when their components are equal, so 2 equal headers
 * at 2 places would be 1 key.
 */
public record LocatedInvoker(Invoker invoker, Map<Object, XmlElement> origins) {

	/**
	 * Stands for the element {@code operations}, which has no record. The list of the operations cannot be the key: all
	 * empty lists can be 1 object.
	 */
	public static final Object OPERATIONS = new Object();

	public LocatedInvoker {
		origins = Collections.unmodifiableMap(origins);
	}

	/** Without the model: a URL in it can hold a credential, and its text can be as long as the file. */
	@Override
	public String toString() {
		return "LocatedInvoker[parts=" + origins.size() + "]";
	}

	public XmlElement originOf(Object part) {
		XmlElement origin = origins.get(part);
		if (origin == null) {
			throw new IllegalArgumentException("The part is not a part of the invoker model.");
		}
		return origin;
	}

}
