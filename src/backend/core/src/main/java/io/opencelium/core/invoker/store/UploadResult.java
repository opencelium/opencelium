package io.opencelium.core.invoker.store;

import java.util.List;

import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.model.InvokerWarning;

/**
 * The result of the upload of 1 invoker file. The result of an old invoker file tells that core converted the file and
 * holds the conversion warnings, also when core keeps nothing. The text of a result shows no file name and no invoker
 * name, because a log line can show the text of a response and a name can hold a value of the file.
 */
sealed interface UploadResult {

	/**
	 * Core keeps a new invoker.
	 *
	 * @param file      the name of the invoker file
	 * @param key       the invoker key of the new invoker
	 * @param name      the invoker name of the new invoker; it differs from the name in the file when the owner used the
	 *                  name already
	 * @param converted {@code true} when the file is an old invoker file that core converted
	 * @param warnings  what core changed in the file, in the order of the changes: the conversion warnings, then the
	 *                  warning about the invoker name; empty when core changed nothing
	 */
	record Created(String file, String key, String name, boolean converted, List<InvokerWarning> warnings)
			implements UploadResult {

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
	 * @param file      the name of the invoker file
	 * @param key       the invoker key of the replaced invoker
	 * @param name      the invoker name of the file, which is now the invoker name of the invoker
	 * @param converted {@code true} when the file is an old invoker file that core converted
	 * @param warnings  the conversion warnings; empty when core did not convert the file or changed nothing
	 */
	record Replaced(String file, String key, String name, boolean converted, List<InvokerWarning> warnings)
			implements UploadResult {

		public Replaced {
			warnings = List.copyOf(warnings);
		}

		@Override
		public String toString() {
			return "Replaced[key=" + key + "]";
		}

	}

	/**
	 * Core keeps nothing, because the check found errors in the file.
	 *
	 * @param file      the name of the invoker file
	 * @param converted {@code true} when the file is an old invoker file that core converted
	 * @param warnings  the conversion warnings; empty when core did not convert the file or changed nothing
	 * @param errors    the errors of the file, in the order of the file
	 */
	record Invalid(String file, boolean converted, List<InvokerWarning> warnings, List<CheckError> errors)
			implements UploadResult {

		public Invalid {
			warnings = List.copyOf(warnings);
			errors = List.copyOf(errors);
		}

		@Override
		public String toString() {
			return "Invalid[errors=" + errors.size() + "]";
		}

	}

}
