package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Objects;

import io.opencelium.common.transport.IfBranch;

/**
 * 1 node of a run at the time of a read of the run record.
 *
 * @param state      the state of the node
 * @param startedAt  the start of the node; {@code null} for a node that did not start
 * @param endedAt    the end of the node; {@code null} for a node that did not start
 * @param statusCode the status code of the last response of the node; {@code null} for a node that did not start, and for a
 *                   node without a response
 * @param branch     the branch that the condition of an IF selected; {@code null} for an IF without a truth value, and for
 *                   each other node
 */
public record RunNode(NodeState state, Instant startedAt, Instant endedAt, Integer statusCode, IfBranch branch) {

	static final RunNode NOT_STARTED = new RunNode(NodeState.NOT_STARTED, null, null, null, null);

	public RunNode {
		Objects.requireNonNull(state, "state");
	}

}
