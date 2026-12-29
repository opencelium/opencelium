package io.opencelium.execution.path;

import java.util.List;

public sealed interface ConditionsResult {

	/** {@code paths} has the path of each error condition for the status code, also of one that does not apply. */
	record Applies(List<String> paths) implements ConditionsResult {

		public Applies {
			paths = List.copyOf(paths);
		}

		/** Only the number: a path can hold a credential in a filter, and a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Applies[paths=" + paths.size() + "]";
		}

	}

	record DoesNotApply() implements ConditionsResult {

	}

	record AboveLimit() implements ConditionsResult {

	}

}
