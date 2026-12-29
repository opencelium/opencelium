package io.opencelium.common.invoker;

import java.util.List;

/**
 * The shape of each element of an array.
 *
 * @param nullable {@code true} when an element can be null
 */
public record Items(String type, String format, Boolean nullable, List<Field> fields, Items items) {

	public Items {
		fields = ModelSupport.copyOf(fields);
	}

}
