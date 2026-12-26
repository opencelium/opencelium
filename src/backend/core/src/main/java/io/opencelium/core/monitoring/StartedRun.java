package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.transport.IfBranch;

/**
 * Collects the changes of 1 run in memory, from the start of the run until its run record has them. So a report of the
 * engine needs no write of the database. The branches of a Parallel report on different threads at the same time, and
 * another thread writes the changes. No thread holds the lock of this object during a write, so a report never waits for the
 * database.
 */
final class StartedRun {

	/**
	 * The most nodes that a write names 1 by 1. The database looks for each named node in the sequence of all nodes. For
	 * some thousand changes in a run with 80,000 nodes, it needs seconds for this. A write of all these nodes needs less than
	 * 0.1 seconds.
	 */
	private static final int MOST_NAMED_NODES = 100;

	/**
	 * The most characters of all names together in a write that names the nodes 1 by 1. The OpenCelium user chooses the
	 * names. For each named node, Spring Data examines each part of the name that starts with a capital letter. For 100
	 * names with 100 characters, this needs 0.2 to 0.4 seconds of the processor, and the watch writes again at a short
	 * interval. A write of all nodes does not examine the names in this way.
	 */
	private static final int MOST_NAMED_CHARACTERS = 2_000;

	private final String run;

	private final Instant startedAt;

	/** Each node by its alias, in the sequence of the workflow. */
	private final Map<String, RunNode> nodes = new LinkedHashMap<>();

	/** The alias of each node with a change that no write has. */
	private Set<String> changed = new HashSet<>();

	/** {@code null} until the end of the run. */
	private End end;

	/** The run record has the start, and with it each node. */
	private boolean startIsStored;

	/** No later write changes the run record: it has the end of the run, or it does not exist any more. */
	private boolean closed;

	/**
	 * @param run       the run ID
	 * @param startedAt the start of the run
	 * @param aliases   the alias of each node of the workflow; no node started yet
	 */
	StartedRun(String run, Instant startedAt, List<String> aliases) {
		this.run = run;
		this.startedAt = startedAt;
		aliases.forEach(alias -> nodes.put(alias, RunNode.NOT_STARTED));
	}

	synchronized void nodeStarted(String alias, Instant at) {
		nodes.put(alias, RunNode.runningSince(at));
		changed.add(alias);
	}

	/**
	 * @param statusCode the status code of the last response of the node; {@code null} for a node without a response
	 * @param branch     the branch that an IF selected; {@code null} for an IF without a truth value, and for each other node
	 */
	synchronized void nodeEnded(String alias, NodeState state, Integer statusCode, IfBranch branch, Instant at) {
		nodes.put(alias, nodes.get(alias).ended(state, at, statusCode, branch));
		changed.add(alias);
	}

	/**
	 * Ends the run. An ended run has no open node. So a node without an end is failed at the end of the run: a defect of the
	 * engine ended the run before the report of the node.
	 */
	synchronized void end(RunState state, Instant endedAt, List<RunError> errors) {
		nodes.replaceAll((alias, node) -> {
			if (node.state() != NodeState.RUNNING) {
				return node;
			}
			changed.add(alias);
			return node.ended(NodeState.FAILED, endedAt, null, null);
		});
		end = new End(state, endedAt, errors);
	}

	/**
	 * Writes the changes that the run record does not have yet, in 1 operation of the database. Without a change, it sends
	 * nothing. The first successful write has each node, because the run record has none before it. After a failure, the
	 * changes stay for the next call. Such a write possibly changed the run record, and the next one has the same values
	 * again, or later ones.
	 * <p>
	 * Only 1 thread at a time can call this method, so that an older state never replaces a later one.
	 *
	 * @return {@code true} when the run ended and its run record needs no later write; also when no run record takes the
	 *         changes, because it was deleted or has an end already
	 */
	boolean write(RunRepository runs) {
		Unwritten next = take();
		if (next == null) {
			return isComplete();
		}
		boolean stored;
		try {
			stored = next.end() == null ? runs.keepRunning(run, startedAt, next.nodes())
					: runs.end(run, next.end().state(), startedAt, next.end().endedAt(), next.nodes(),
							next.end().errors());
		}
		catch (RuntimeException | Error failure) {
			giveBack(next);
			throw failure;
		}
		return finish(next, stored);
	}

	/** @return the changes for the next write; {@code null} when there is nothing to write */
	private synchronized Unwritten take() {
		if (closed || startIsStored && end == null && changed.isEmpty()) {
			return null;
		}
		boolean complete = !startIsStored || !canBeNamed(changed);
		Map<String, RunNode> states;
		if (complete) {
			states = new LinkedHashMap<>(nodes);
		}
		else {
			states = new LinkedHashMap<>();
			changed.forEach(alias -> states.put(alias, nodes.get(alias)));
		}
		Unwritten next = new Unwritten(changed, new ChangedNodes(states, complete), end);
		changed = new HashSet<>();
		return next;
	}

	private static boolean canBeNamed(Set<String> aliases) {
		return aliases.size() <= MOST_NAMED_NODES
				&& aliases.stream().mapToInt(String::length).sum() <= MOST_NAMED_CHARACTERS;
	}

	private synchronized void giveBack(Unwritten failed) {
		failed.aliases().addAll(changed);
		changed = failed.aliases();
	}

	private synchronized boolean finish(Unwritten written, boolean stored) {
		startIsStored = true;
		closed = !stored || written.end() != null;
		return isComplete();
	}

	private synchronized boolean isComplete() {
		return closed && end != null;
	}

	/**
	 * @param aliases the alias of each node with a change since the last write
	 * @param nodes   the nodes of the write
	 * @param end     the end of the run; {@code null} for a run that did not end
	 */
	private record Unwritten(Set<String> aliases, ChangedNodes nodes, End end) {

	}

	/**
	 * @param errors the reasons of a failed run, or the errors of a stopped run after its stop
	 */
	private record End(RunState state, Instant endedAt, List<RunError> errors) {

	}

}
