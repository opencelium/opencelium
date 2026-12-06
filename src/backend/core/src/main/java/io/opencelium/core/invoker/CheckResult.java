package io.opencelium.core.invoker;

import java.util.List;

/**
 * The result of the check of 1 invoker file: the errors of the file. A file without an error is valid.
 *
 * @param errors the errors of the file, in the order of the file; empty when the file is valid
 */
record CheckResult(List<CheckError> errors) {

	CheckResult {
		errors = List.copyOf(errors);
	}

	/** @return {@code true} when the file has no error */
	boolean valid() {
		return errors.isEmpty();
	}

}
