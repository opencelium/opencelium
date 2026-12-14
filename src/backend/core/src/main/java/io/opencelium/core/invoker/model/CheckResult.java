package io.opencelium.core.invoker.model;

import java.util.List;

import io.opencelium.common.invoker.Invoker;

/**
 * The result of the check of 1 invoker file: the invoker model of a valid file, or the errors of an invalid file. The
 * result of an old invoker file also tells that core converted the file, and it holds the conversion warnings.
 *
 * @param errors    the errors of the file, in the order of the file; empty when the file is valid
 * @param invoker   the invoker model of the file; {@code null} when the file has errors
 * @param converted {@code true} when the file is an old invoker file and the result is the result of its converted
 *                  invoker
 * @param warnings  the conversion warnings; empty when the file is not converted
 */
public record CheckResult(List<CheckError> errors, Invoker invoker, boolean converted,
		List<InvokerWarning> warnings) {

	/** The largest number of errors of 1 file: the structure check and the rule sets each stop there. */
	public static final int MAX_ERRORS = 100;

	public CheckResult {
		errors = List.copyOf(errors);
		warnings = List.copyOf(warnings);
		if (errors.isEmpty() == (invoker == null)) {
			throw new IllegalArgumentException("A valid file has a model and no error; an invalid file the reverse.");
		}
		if (!converted && !warnings.isEmpty()) {
			throw new IllegalArgumentException("Only a converted file has conversion warnings.");
		}
	}

	/** @return the result of a file without an error that core did not convert */
	public static CheckResult valid(Invoker invoker) {
		return new CheckResult(List.of(), invoker, false, List.of());
	}

	/** @return the result of a file with errors that core did not convert */
	public static CheckResult invalid(List<CheckError> errors) {
		return new CheckResult(errors, null, false, List.of());
	}

	/**
	 * @param conversionWarnings the warnings of the conversion that gave the file of this result
	 * @return this result for a file that core converted: the same errors or model, with the warnings
	 */
	public CheckResult convertedWith(List<InvokerWarning> conversionWarnings) {
		return new CheckResult(errors, invoker, true, conversionWarnings);
	}

	/** @return {@code true} when the file has no error */
	public boolean valid() {
		return errors.isEmpty();
	}

}
