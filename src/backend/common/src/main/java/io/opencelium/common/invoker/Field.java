package io.opencelium.common.invoker;

import java.util.List;

/**
 * A field of a body.
 *
 * @param name     the name of the field
 * @param index    the index of an indexed field of an array, in place of a name
 * @param type     the name of the type
 * @param format   the name of the format of the type
 * @param required {@code true} when the body needs the field
 * @param nullable {@code true} when the value can be null
 * @param fields   the child fields
 * @param items    the shape of each element of an array
 * @param value    the default value in the JSON type of the type: a decimal, a boolean or a text; the text of the
 *                 record shows no content of it
 */
public record Field(String name, Integer index, String type, String format, Boolean required, Boolean nullable,
		List<Field> fields, Items items, Object value) {

	public Field {
		fields = ModelSupport.copyOf(fields);
	}

	@Override
	public String toString() {
		return "Field[name=" + name + ", index=" + index + ", type=" + type + ", format=" + format + ", required="
				+ required + ", nullable=" + nullable + ", fields=" + fields + ", items=" + items + ", value="
				+ ModelSupport.masked(value) + "]";
	}

}
