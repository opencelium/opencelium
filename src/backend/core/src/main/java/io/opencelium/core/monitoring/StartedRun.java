package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.opencelium.common.transport.IfBranch;

/**
 * Collects the changes of the nodes of 1 run in memory, from the start of the run to its end. So a report on a node needs
 * no write of the database. The branches of a Parallel report on different threads at the same time, and the class is safe
 * for that.
 */
final class StartedRun {

	private final Instant startedAt;

	private final RunWrites writes;

	/** Each node by its alias, in the sequence of the workflow. */
	private final Map<String, RunNode> nodes = new LinkedHashMap<>();

	/** The start of each node that has no end yet. */
	private final Map<String, Instant> openNodes = new HashMap<>();

	/**
	 * @param startedAt the start of the run
	 * @param aliases   the alias of each node of the workflow; no node started yet
	 * @param writes    writes each change of this run to its run record
	 */
	StartedRun(Instant startedAt, List<String> aliases, RunWrites writes) {
		this.startedAt = startedAt;
		this.writes = writes;
		aliases.forEach(alias -> nodes.put(alias, RunNode.NOT_STARTED));
	}

	Instant startedAt() {
		return startedAt;
	}

	RunWrites writes() {
		return writes;
	}

	synchronized void nodeStarted(String alias, Instant at) {
		openNodes.put(alias, at);
	}

	/**
	 * @param statusCode the status code of the last response of the node; {@code null} for a node without a response
	 * @param branch     the branch that an IF selected; {@code null} for an IF without a truth value, and for each other node
	 */
	synchronized void nodeEnded(String alias, NodeState state, Integer statusCode, IfBranch branch, Instant at) {
		nodes.put(alias, new RunNode(state, openNodes.remove(alias), at, statusCode, branch));
	}

	/**
	 * Gives each node at the end of the run. An ended run has no open node. So a node without an end is failed at the end of
	 * the run: a defect of the engine ended the run before the report of the node.
	 *
	 * @param endedAt the end of the run
	 * @return a copy, in the sequence of the workflow
	 */
	synchronized Map<String, RunNode> nodesAtTheEnd(Instant endedAt) {
		Map<String, RunNode> atTheEnd = new LinkedHashMap<>(nodes);
		openNodes.forEach(
				(alias, start) -> atTheEnd.put(alias, new RunNode(NodeState.FAILED, start, endedAt, null, null)));
		return atTheEnd;
	}

}
