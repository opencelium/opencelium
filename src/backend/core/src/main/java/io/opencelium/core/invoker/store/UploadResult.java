package io.opencelium.core.invoker.store;

import java.util.List;

import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.model.InvokerWarning;

/**
 * The text of a result shows no file name and no invoker name: a log line can show it, and a name can hold a value of
 * the file.
 */
sealed interface UploadResult {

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
