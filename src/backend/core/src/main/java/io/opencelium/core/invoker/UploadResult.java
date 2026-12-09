package io.opencelium.core.invoker;

import java.util.List;

/**
 * The result of the upload of 1 invoker file. The text of a result shows no file name and no invoker name, because a
 * log line can show the text of a response and a name can hold a value of the file.
 */
sealed interface UploadResult {

	/**
	 * Core keeps a new invoker.
	 *
	 * @param file the name of the invoker file
	 * @param key  the invoker key of the new invoker
	 * @param name the invoker name of the new invoker
	 */
	record Created(String file, String key, String name) implements UploadResult {

		@Override
		public String toString() {
			return "Created[key=" + key + "]";
		}

	}

	/**
	 * Core keeps nothing, because the check found errors in the file.
	 *
	 * @param file   the name of the invoker file
	 * @param errors the errors of the file, in the order of the file
	 */
	record Invalid(String file, List<CheckError> errors) implements UploadResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

		@Override
		public String toString() {
			return "Invalid[errors=" + errors.size() + "]";
		}

	}

}
