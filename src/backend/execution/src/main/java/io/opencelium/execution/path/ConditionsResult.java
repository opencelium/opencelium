package io.opencelium.execution.path;

import java.util.List;

/** What the error conditions of an operation of an invoker tell about 1 response, in the limits of a run. */
public sealed interface ConditionsResult {

	/**
	 * At least 1 error condition applies.
	 *
	 * @param paths the path of each error condition for the status code of the response, for a message. A path can hold a
	 *              credential in a filter.
	 */
	record Applies(List<String> paths) implements ConditionsResult {

		/** Copies the list, so that the result does not change after its constructor. */
		public Applies {
			paths = List.copyOf(paths);
		}

		/** Only the number of the paths, because a log line shows a record. */
		@Override
		public String toString() {
			return "Applies[paths=" + paths.size() + "]";
		}

	}

	/** No error condition applies, also when the operation has none for the status code. */
	record DoesNotApply() implements ConditionsResult {

	}

	/** A condition did not read the response, because the response or the evaluation is above a limit. */
	record AboveLimit() implements ConditionsResult {

	}

}
