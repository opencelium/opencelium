package io.opencelium.common.invoker;

import java.util.List;

public record Body(String contentType, String type, Boolean graphql, List<Field> fields, Items items) {

	public Body {
		fields = ModelSupport.copyOf(fields);
	}

}
