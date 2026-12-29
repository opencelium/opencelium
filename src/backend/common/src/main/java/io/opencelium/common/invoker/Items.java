package io.opencelium.common.invoker;

import java.util.List;

public record Items(String type, String format, Boolean nullable, List<Field> fields, Items items) {

	public Items {
		fields = ModelSupport.copyOf(fields);
	}

}
