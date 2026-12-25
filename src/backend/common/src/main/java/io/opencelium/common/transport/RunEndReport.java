package io.opencelium.common.transport;

import java.util.List;
import java.util.Objects;

/**
 * The end of 1 run.
 *
 * @param run    the run ID
 * @param state  the state after the end
 * @param errors the reasons of a failed run, 100 or less
 * @param nodes  the alias of each node of the workflow. A run that fails before its start has no other report, so this one
 *               names the nodes, and no node started.
 */
public record RunEndReport(String run, RunEndState state, List<ReportedError> errors, List<String> nodes) {

	/** Copies the lists, so that the report does not change after its constructor. */
	public RunEndReport {
		Objects.requireNonNull(run, "run");
		Objects.requireNonNull(state, "state");
		errors = List.copyOf(errors);
		nodes = List.copyOf(nodes);
	}

}
