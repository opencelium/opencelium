package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

public record RunView(String run, WorkflowOfRun workflow, StartedBy startedBy, Instant requestedAt,
		Instant startBefore, RunState state, @Nullable WaitReason waitReason, Instant startedAt, Instant endedAt,
		StopRequest stop, int restarts, Map<String, RunNode> nodes, List<RunError> errors) {

	public RunView {
		Objects.requireNonNull(run, "run");
		Objects.requireNonNull(workflow, "workflow");
		Objects.requireNonNull(startedBy, "startedBy");
		Objects.requireNonNull(requestedAt, "requestedAt");
		Objects.requireNonNull(startBefore, "startBefore");
		Objects.requireNonNull(state, "state");
		// Not Map.copyOf: it loses the order, and it is slow when many aliases have 1 hash code.
		nodes = nodes == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
		errors = List.copyOf(errors);
	}

}
