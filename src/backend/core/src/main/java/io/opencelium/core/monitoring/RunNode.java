package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Objects;

import io.opencelium.common.transport.IfBranch;

public record RunNode(NodeState state, Instant startedAt, Instant endedAt, Integer statusCode, IfBranch branch) {

	static final RunNode NOT_STARTED = new RunNode(NodeState.NOT_STARTED, null, null, null, null);

	public RunNode {
		Objects.requireNonNull(state, "state");
	}

	static RunNode runningSince(Instant startedAt) {
		return new RunNode(NodeState.RUNNING, startedAt, null, null, null);
	}

	RunNode ended(NodeState state, Instant endedAt, Integer statusCode, IfBranch branch) {
		return new RunNode(state, startedAt, endedAt, statusCode, branch);
	}

	RunNode afterTheRun(Instant endedAt) {
		return state == NodeState.RUNNING ? ended(NodeState.FAILED, endedAt, null, null) : this;
	}

}
