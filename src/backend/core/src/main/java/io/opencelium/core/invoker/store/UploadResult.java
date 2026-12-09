package io.opencelium.core.invoker.store;

import java.util.List;

import io.opencelium.core.invoker.CheckError;

/**
 * The result of the upload of 1 invoker file. The text of a result shows no file name and no invoker name, because a
 * log line can show the text of a response and a name can hold a value of the file.
 */
sealed interface UploadResult {

	/**
	 * Core keeps a new invoker.
	 *
	 * @param file     the name of the invoker file
	 * @param key      the invoker key of the new invoker
	 * @param name     the invoker name of the new invoker; it differs from the name in the file when the owner used the
	 *                 name already
	 * @param warnings what core changed in the file, in the order of the changes; empty when core changed nothing
	 */
	record Created(String file, String key, String name, List<UploadWarning> warnings) implements UploadResult {

		public Created {
			warnings = List.copyOf(warnings);
		}

		@Override
		public String toString() {
			return "Created[key=" + key + "]";
		}

	}

	/**
	 * Core replaced the parts of an invoker of the owner with the parts of the file. The invoker keeps its invoker key.
	 *
	 * @param file the name of the invoker file
	 * @param key  the invoker key of the replaced invoker
	 * @param name the invoker name of the file, which is now the invoker name of the invoker
	 */
	record Replaced(String file, String key, String name) implements UploadResult {

		@Override
		public String toString() {
			return "Replaced[key=" + key + "]";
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
