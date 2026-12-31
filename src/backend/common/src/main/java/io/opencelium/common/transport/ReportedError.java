package io.opencelium.common.transport;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Must hold no value of the workflow or of the run, because each OpenCelium user who can read the run record sees it.
 * {@code alias} is {@code null} for an error of the full run. {@code position}, {@code request} and
 * {@code element} count from 0, {@code line} from 1.
 */
public record ReportedError(String alias, String path, String code, Integer position, Integer line, String error,
		String reason, String step, Integer statusCode, String errorId, String message, List<Integer> rounds,
		@Nullable Integer request, @Nullable Integer element) {

	public ReportedError {
		rounds = List.copyOf(rounds);
	}

	public ReportedError(String alias, String path, String code, Integer position, Integer line, String error,
			String reason, String step, Integer statusCode, String errorId, String message, List<Integer> rounds) {
		this(alias, path, code, position, line, error, reason, step, statusCode, errorId, message, rounds, null, null);
	}

	public ReportedError(String alias, String path, String code, Integer position, Integer line, String error,
			String reason, String step, Integer statusCode, String errorId, String message) {
		this(alias, path, code, position, line, error, reason, step, statusCode, errorId, message, List.of());
	}

	public ReportedError(String alias, String path, String code, Integer position, String reason, String step,
			Integer statusCode, String errorId, String message) {
		this(alias, path, code, position, null, null, reason, step, statusCode, errorId, message);
	}

	public ReportedError(String alias, String path, String code, Integer position, String reason, Integer statusCode,
			String errorId, String message) {
		this(alias, path, code, position, reason, null, statusCode, errorId, message);
	}

	public ReportedError(String alias, String path, String code, Integer position, String message) {
		this(alias, path, code, position, null, null, null, message);
	}

	public ReportedError inRounds(List<Integer> rounds) {
		return new ReportedError(alias, path, code, position, line, error, reason, step, statusCode, errorId, message,
				rounds, request, element);
	}

}
