package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Objects;

/**
 * 1 node of a run at the time of a read of the run record.
 *
 * @param state      the state of the node
 * @param startedAt  the start of the node; {@code null} for a node that did not start
 * @param endedAt    the end of the node; {@code null} for a node that did not start
 * @param statusCode the status code of the last response of the node; {@code null} for a node that did not start, and for a
 *                   node without a response
 */
public record RunNode(NodeState state, Instant startedAt, Instant endedAt, Integer statusCode) {

	static final RunNode NOT_STARTED = new RunNode(NodeState.NOT_STARTED, null, null, null);

	public RunNode {
		Objects.requireNonNull(state, "state");
	}

}
