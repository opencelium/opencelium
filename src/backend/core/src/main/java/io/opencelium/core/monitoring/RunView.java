package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import io.opencelium.core.workflow.WorkflowRevision;

/**
 * A run record at the time of its read.
 *
 * @param run         the run ID
 * @param workflow    the workflow with the name and the revision number of the start; a later change does not change them
 * @param startedBy   who started the run
 * @param requestedAt the time of the request that started the run
 * @param startBefore the latest start time: a run that waits at this time is failed
 * @param state       the state of the run
 * @param endedAt     the end of the run; {@code null} for a run that waits
 * @param errors      the reasons of a failed run, at least 1; empty for a run that waits
 */
public record RunView(String run, WorkflowRevision workflow, StartedBy startedBy, Instant requestedAt,
		Instant startBefore, RunState state, Instant endedAt, List<RunError> errors) {

	public RunView {
		Objects.requireNonNull(run, "run");
		Objects.requireNonNull(workflow, "workflow");
		Objects.requireNonNull(startedBy, "startedBy");
		Objects.requireNonNull(requestedAt, "requestedAt");
		Objects.requireNonNull(startBefore, "startBefore");
		Objects.requireNonNull(state, "state");
		errors = List.copyOf(errors);
	}

}
