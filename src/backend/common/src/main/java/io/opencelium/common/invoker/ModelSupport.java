package io.opencelium.common.invoker;

import java.util.List;

/** The small helpers that the records of the invoker model share. */
final class ModelSupport {

	private static final String MASK = "****";

	private ModelSupport() {
	}

	/** @return an unmodifiable copy of the list; {@code null} when the list is {@code null}, a part the file lacks */
	static <T> List<T> copyOf(List<T> list) {
		return list == null ? null : List.copyOf(list);
	}

	/**
	 * A value of an invoker file can be a credential, and a log line can show the text of a record, for example the
	 * body of a response that Spring writes to the log. So a record shows a mask in place of a value.
	 *
	 * @return the text {@code null} for a value that is not there, and else a mask without any part of the value
	 */
	static String masked(Object value) {
		return value == null ? "null" : MASK;
	}

}
