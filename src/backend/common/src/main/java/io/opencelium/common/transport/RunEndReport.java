package io.opencelium.common.transport;

import java.util.List;
import java.util.Objects;

/**
 * The end of 1 run.
 *
 * @param run    the run ID
 * @param state  the state after the end
 * @param errors the reasons of a failed run, or the errors of a stopped run that came after its stop, and then for each end
 *               state the errors of the nodes whose failure does not stop the run; {@value #MAX_ERRORS} or less together
 * @param nodes  the alias of each node of the workflow for a run that fails or is stopped before its start: it has no other
 *               report, and no node started. Empty for a run that started, because the report of its start names the nodes.
 */
public record RunEndReport(String run, RunEndState state, List<ReportedError> errors, List<String> nodes) {

	/** The most errors of 1 run. */
	public static final int MAX_ERRORS = 100;

	/** Copies the lists, so that the report does not change after its constructor. */
	public RunEndReport {
		Objects.requireNonNull(run, "run");
		Objects.requireNonNull(state, "state");
		errors = List.copyOf(errors);
		nodes = List.copyOf(nodes);
	}

}
