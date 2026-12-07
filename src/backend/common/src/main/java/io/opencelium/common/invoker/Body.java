package io.opencelium.common.invoker;

import java.util.List;

/**
 * The shape of a body, from the element {@code body}.
 *
 * @param contentType the media type of the body
 * @param type        {@code object} or {@code array}
 * @param graphql     {@code true} for a GraphQL body
 * @param fields      the fields
 * @param items       the shape of each element of an array
 */
public record Body(String contentType, String type, Boolean graphql, List<Field> fields, Items items) {

	public Body {
		fields = ModelSupport.copyOf(fields);
	}

}
