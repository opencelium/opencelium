package io.opencelium.core.invoker;

import java.util.List;

import io.opencelium.common.invoker.Invoker;

/**
 * The result of the check of 1 invoker file: the invoker model of a valid file, or the errors of an invalid file.
 *
 * @param errors  the errors of the file, in the order of the file; empty when the file is valid
 * @param invoker the invoker model of the file; {@code null} when the file has errors
 */
record CheckResult(List<CheckError> errors, Invoker invoker) {

	CheckResult {
		errors = List.copyOf(errors);
		if (errors.isEmpty() == (invoker == null)) {
			throw new IllegalArgumentException("A valid file has a model and no error; an invalid file the reverse.");
		}
	}

	/** @return the result of a file without an error */
	static CheckResult valid(Invoker invoker) {
		return new CheckResult(List.of(), invoker);
	}

	/** @return the result of a file with errors */
	static CheckResult invalid(List<CheckError> errors) {
		return new CheckResult(errors, null);
	}

	/** @return {@code true} when the file has no error */
	boolean valid() {
		return errors.isEmpty();
	}

}
