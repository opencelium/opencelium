package io.opencelium.core.invoker.model;

import java.util.List;

import io.opencelium.common.invoker.Invoker;

public record CheckResult(List<CheckError> errors, Invoker invoker, boolean converted,
		List<InvokerWarning> warnings) {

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

	public static CheckResult valid(Invoker invoker) {
		return new CheckResult(List.of(), invoker, false, List.of());
	}

	public static CheckResult invalid(List<CheckError> errors) {
		return new CheckResult(errors, null, false, List.of());
	}

	public CheckResult convertedWith(List<InvokerWarning> conversionWarnings) {
		return new CheckResult(errors, invoker, true, conversionWarnings);
	}

	public boolean valid() {
		return errors.isEmpty();
	}

}
