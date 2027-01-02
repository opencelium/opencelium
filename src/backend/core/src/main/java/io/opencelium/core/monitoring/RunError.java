package io.opencelium.core.monitoring;

import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.ReportedError;

/**
 * Each OpenCelium user who can read the run record sees an error. So it must hold no secret, no value of a node, of the
 * run, of a connector or of a global variable, and no name of a connector. An HTTP client reads the {@code code}, so a
 * code must not change.
 */
public record RunError(String code, String message, String alias, String path, Integer position, Integer line,
		String error, String reason, String step, Integer statusCode, String errorId, List<String> missing,
		List<Integer> rounds, @Nullable Integer request, @Nullable Integer element, @Nullable String cause,
		@Nullable String repair) {

	public RunError {
		Objects.requireNonNull(code, "code");
		Objects.requireNonNull(message, "message");
		missing = List.copyOf(missing);
		rounds = List.copyOf(rounds);
	}

	public RunError(String code, String message, String alias, String path, Integer position, Integer line,
			String error, String reason, String step, Integer statusCode, String errorId, List<String> missing,
			List<Integer> rounds, @Nullable Integer request, @Nullable Integer element) {
		this(code, message, alias, path, position, line, error, reason, step, statusCode, errorId, missing, rounds,
				request, element, null, null);
	}

	public RunError(String code, String message, String alias, String path, Integer position, Integer line,
			String error, String reason, String step, Integer statusCode, String errorId, List<String> missing,
			List<Integer> rounds) {
		this(code, message, alias, path, position, line, error, reason, step, statusCode, errorId, missing, rounds, null,
				null);
	}

	public RunError(String code, String message) {
		this(code, message, null, null, List.of());
	}

	public RunError(String code, String message, String alias, String path, List<String> missing) {
		this(code, message, alias, path, null, null, null, null, null, null, null, missing);
	}

	public RunError(String code, String message, String alias, String path, Integer position, Integer line,
			String error, String reason, String step, Integer statusCode, String errorId, List<String> missing) {
		this(code, message, alias, path, position, line, error, reason, step, statusCode, errorId, missing, List.of());
	}

	static RunError of(ReportedError error) {
		return new RunError(error.code(), error.message(), error.alias(), error.path(), error.position(), error.line(),
				error.error(), error.reason(), error.step(), error.statusCode(), error.errorId(), List.of(),
				error.rounds(), error.request(), error.element());
	}

}
