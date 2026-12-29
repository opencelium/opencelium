package io.opencelium.common.invoker;

import java.util.List;

/** The shape of a body, from the element {@code body}. */
public record Body(String contentType, String type, Boolean graphql, List<Field> fields, Items items) {

	public Body {
		fields = ModelSupport.copyOf(fields);
	}

}
