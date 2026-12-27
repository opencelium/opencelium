package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A run record at the time of its read.
 *
 * @param run         the run ID
 * @param workflow    the workflow with the name and the revision number of the version that the run uses
 * @param startedBy   who started the run
 * @param requestedAt the time of the request that started the run
 * @param startBefore the latest start time: a run without a start at this time is failed
 * @param state       the state of the run
 * @param startedAt   the time at which the engine started to execute the order of the workflow; {@code null} for a run that
 *                    did not come to it
 * @param endedAt     the end of the run; {@code null} for a run that did not end. For a run whose process ended without a
 *                    report, it is the last time at which core wrote the run record.
 * @param stop        the first stop by an OpenCelium user; {@code null} for a run without one. After its turn, the run can
 *                    still wait or be open, and it can end as without the stop.
 * @param nodes       each node by its alias, in the sequence of its workflow; {@code null} until the engine reports the
 *                    result of its examination of the workflow
 * @param errors      the reasons of a failed run, at least 1, or the errors of a stopped run after its stop. After them, also
 *                    for a completed run, the errors of the nodes whose failure did not stop the run. Empty for a run that
 *                    did not end.
 */
public record RunView(String run, WorkflowOfRun workflow, StartedBy startedBy, Instant requestedAt,
		Instant startBefore, RunState state, Instant startedAt, Instant endedAt, StopRequest stop,
		Map<String, RunNode> nodes, List<RunError> errors) {

	public RunView {
		Objects.requireNonNull(run, "run");
		Objects.requireNonNull(workflow, "workflow");
		Objects.requireNonNull(startedBy, "startedBy");
		Objects.requireNonNull(requestedAt, "requestedAt");
		Objects.requireNonNull(startBefore, "startBefore");
		Objects.requireNonNull(state, "state");
		// Not Map.copyOf: it loses the order, and it becomes slow when many aliases have the same hash code.
		nodes = nodes == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
		errors = List.copyOf(errors);
	}

}
