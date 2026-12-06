package io.opencelium.common.invoker;

import java.util.List;

/**
 * The shape of each element of an array.
 *
 * @param type     the name of the type
 * @param format   the name of the format of the type
 * @param nullable {@code true} when an element can be null
 * @param fields   the child fields of an element that is an object
 * @param items    the shape of each element of an element that is an array
 */
public record Items(String type, String format, Boolean nullable, List<Field> fields, Items items) {

	public Items {
		fields = ModelSupport.copyOf(fields);
	}

}
