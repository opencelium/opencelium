package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.IfBranch;
import io.opencelium.common.transport.RequestCounts;

/**
 * A running node in a LOOP can have {@code endedAt} too, the end of its last execution until now: after the loss of the
 * process, only this gives the end of the node. No response shows it before the end of the LOOP.
 */
public record RunNode(NodeState state, Instant startedAt, Instant endedAt, Integer statusCode, IfBranch branch,
		@Nullable NodeExecutions executions, @Nullable LoopRounds rounds, long repeats, @Nullable NodeRequests requests) {

	public static final RunNode NOT_STARTED = new RunNode(NodeState.NOT_STARTED, null, null, null, null);

	public RunNode {
		Objects.requireNonNull(state, "state");
	}

	public RunNode(NodeState state, Instant startedAt, Instant endedAt, Integer statusCode, IfBranch branch,
			@Nullable NodeExecutions executions, @Nullable LoopRounds rounds, long repeats) {
		this(state, startedAt, endedAt, statusCode, branch, executions, rounds, repeats, null);
	}

	public RunNode(NodeState state, Instant startedAt, Instant endedAt, Integer statusCode, IfBranch branch,
			@Nullable NodeExecutions executions, @Nullable LoopRounds rounds) {
		this(state, startedAt, endedAt, statusCode, branch, executions, rounds, 0);
	}

	public RunNode(NodeState state, Instant startedAt, Instant endedAt, Integer statusCode, IfBranch branch) {
		this(state, startedAt, endedAt, statusCode, branch, null, null);
	}

	public static RunNode runningSince(Instant startedAt) {
		return new RunNode(NodeState.RUNNING, startedAt, null, null, null);
	}

	public RunNode ended(NodeState state, Instant endedAt, Integer statusCode, IfBranch branch, long repeats,
			@Nullable NodeRequests requests) {
		return new RunNode(state, startedAt, endedAt, statusCode, branch, executions, rounds, repeats, requests);
	}

	public RunNode withAStartedExecution(Instant at) {
		NodeExecutions before = executions == null ? NodeExecutions.NONE : executions;
		return new RunNode(NodeState.RUNNING, startedAt == null ? at : startedAt, endedAt, null, null,
				before.withAStart(), rounds, repeats, requests);
	}

	public RunNode withAnEndedExecution(NodeState state, Instant at, long moreRepeats,
			@Nullable RequestCounts moreRequests) {
		return new RunNode(NodeState.RUNNING, startedAt, at, null, null, executions.withAnEnd(state), rounds,
				repeats + moreRepeats, NodeRequests.sum(requests, moreRequests));
	}

	public RunNode withMoreRounds(int number) {
		return with((rounds == null ? LoopRounds.NONE : rounds).withMore(number));
	}

	public RunNode withAnEndedRound() {
		return with(rounds.withAnEnd());
	}

	private RunNode with(LoopRounds changed) {
		return new RunNode(state, startedAt, endedAt, statusCode, branch, executions, changed, repeats, requests);
	}

	public RunNode afterItsLoop() {
		return ended(executions.lastState(), endedAt, null, null, repeats, requests);
	}

	/** Between 2 rounds, a node in a LOOP is running and not open. */
	public boolean isOpen() {
		return state == NodeState.RUNNING && (executions == null || executions.running() > 0);
	}

	public RunNode afterTheRun(Instant endedAt) {
		if (state != NodeState.RUNNING) {
			return this;
		}
		if (executions == null) {
			return ended(NodeState.FAILED, endedAt, null, null, repeats, requests);
		}
		NodeExecutions last = executions.afterTheRun();
		return new RunNode(last.lastState(), startedAt, isOpen() ? endedAt : this.endedAt, null, null, last, rounds,
				repeats, requests);
	}

}
