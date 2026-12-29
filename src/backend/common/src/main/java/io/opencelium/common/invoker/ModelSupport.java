package io.opencelium.common.invoker;

import java.util.List;

final class ModelSupport {

	private static final String MASK = "****";

	private ModelSupport() {
	}

	static <T> List<T> copyOf(List<T> list) {
		return list == null ? null : List.copyOf(list);
	}

	/** A value of an invoker file can be a credential, and a log line can show the text of a record. */
	static String masked(Object value) {
		return value == null ? "null" : MASK;
	}

}
