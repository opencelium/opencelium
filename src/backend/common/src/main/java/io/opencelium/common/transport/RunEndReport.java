package io.opencelium.common.transport;

import java.util.List;
import java.util.Objects;

/**
 * {@code nodes} has the alias of each node for a run whose flow never started, because this is its only report. Else it
 * is empty, because {@link RunReports#runStarted} named them.
 */
public record RunEndReport(String run, RunEndState state, List<ReportedError> errors,
		List<ReportedError> acceptedErrors, List<String> nodes) {

	/** For {@code errors} and {@code acceptedErrors} together. */
	public static final int MAX_ERRORS = 100;

	public RunEndReport {
		Objects.requireNonNull(run, "run");
		Objects.requireNonNull(state, "state");
		errors = List.copyOf(errors);
		acceptedErrors = List.copyOf(acceptedErrors);
		nodes = List.copyOf(nodes);
	}

	public RunEndReport(String run, RunEndState state, List<ReportedError> errors, List<String> nodes) {
		this(run, state, errors, List.of(), nodes);
	}

}
