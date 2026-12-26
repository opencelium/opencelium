package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Objects;

import io.opencelium.common.transport.IfBranch;

/**
 * 1 node of a run at the time of a read of the run record.
 *
 * @param state      the state of the node
 * @param startedAt  the start of the node; {@code null} for a node that did not start
 * @param endedAt    the end of the node; {@code null} for a node that did not end
 * @param statusCode the status code of the last response of the node; {@code null} for a node that did not end, and for a
 *                   node without a response
 * @param branch     the branch that the condition of an IF selected; {@code null} for an IF without a truth value, and for
 *                   each other node
 */
public record RunNode(NodeState state, Instant startedAt, Instant endedAt, Integer statusCode, IfBranch branch) {

	static final RunNode NOT_STARTED = new RunNode(NodeState.NOT_STARTED, null, null, null, null);

	public RunNode {
		Objects.requireNonNull(state, "state");
	}

	/** @return a node that started at this time, and that has no result yet */
	static RunNode runningSince(Instant startedAt) {
		return new RunNode(NodeState.RUNNING, startedAt, null, null, null);
	}

	/**
	 * Gives this node after its end, with the start that it has.
	 *
	 * @param state      the state after the end
	 * @param endedAt    the end of the node
	 * @param statusCode the status code of the last response; {@code null} for a node without a response
	 * @param branch     the branch that an IF selected; {@code null} for each node without one
	 */
	RunNode ended(NodeState state, Instant endedAt, Integer statusCode, IfBranch branch) {
		return new RunNode(state, startedAt, endedAt, statusCode, branch);
	}

	/**
	 * Gives this node after the end of its run, which has no open node. So a node without a result is failed then.
	 *
	 * @param endedAt the end of the run
	 * @return this node when it is not open
	 */
	RunNode afterTheRun(Instant endedAt) {
		return state == NodeState.RUNNING ? ended(NodeState.FAILED, endedAt, null, null) : this;
	}

}
