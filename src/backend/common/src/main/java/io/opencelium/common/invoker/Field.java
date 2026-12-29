package io.opencelium.common.invoker;

import java.util.List;

/**
 * A field of a body.
 *
 * @param nullable {@code true} when the value can be null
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
