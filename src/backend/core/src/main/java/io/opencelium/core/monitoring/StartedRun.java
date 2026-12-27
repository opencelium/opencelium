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

	private static final String INTERNAL_ERROR = "internal-error";

	private final String run;

	private final Instant startedAt;

	/** Each node by its alias, in the sequence of the workflow. */
	private final Map<String, RunNode> nodes = new LinkedHashMap<>();

	/** The alias of each node with a change that no write has. */
	private Set<String> changed = new HashSet<>();

	/** The alias of each node whose failure does not stop the run. */
	private final Set<String> acceptedFailures = new HashSet<>();

	/** {@code null} until the end of the run. */
	private End end;

	/** The run record has the start, and with it each node. */
	private boolean startIsStored;

	/** No later write changes the run record: it has an end of the run, or it does not exist any more. */
	private boolean closed;

	/** The time of the last write that the run record took, because each write is a sign of life; at first the start. */
	private Instant lastSignOfLife;

	/** The last time at which the run record had each change of the run and needed no write; at first the start. */
	private Instant upToDateAt;

	/** The time of the write that is open or comes next. */
	private Instant now;

	/**
	 * @param run       the run ID
	 * @param startedAt the start of the run
	 * @param aliases   the alias of each node of the workflow; no node started yet
	 */
	StartedRun(String run, Instant startedAt, List<String> aliases) {
		this.run = run;
		this.startedAt = startedAt;
		this.lastSignOfLife = startedAt;
		this.upToDateAt = startedAt;
		this.now = startedAt;
		aliases.forEach(alias -> nodes.put(alias, RunNode.NOT_STARTED));
	}

	/** Changes nothing after the end of the run: at the end of its process, a node can report later than the run. */
	synchronized void nodeStarted(String alias, Instant at) {
		if (end == null) {
			nodes.put(alias, RunNode.runningSince(at));
			changed.add(alias);
		}
	}

	/**
	 * Changes nothing after the end of the run, as {@link #nodeStarted} does.
	 *
	 * @param statusCode the status code of the last response of the node; {@code null} for a node without a response
	 * @param branch     the branch that an IF selected; {@code null} for an IF without a truth value, and for each other node
	 */
	synchronized void nodeEnded(String alias, NodeState state, Integer statusCode, IfBranch branch, Instant at) {
		if (end == null) {
			nodes.put(alias, nodes.get(alias).ended(state, at, statusCode, branch));
			changed.add(alias);
		}
	}

	/** Remembers a node whose failure does not stop the run, so that its error comes after all other errors of the run. */
	synchronized void failureIsAccepted(String alias) {
		acceptedFailures.add(alias);
	}

	/**
	 * Ends the run. An ended run has no open node. So a node without an end is failed at the end of the run. This has 2
	 * reasons: a defect of the engine ended the run before the report of the node, and then the run has the error of the
	 * defect. Or the process ended during a request of the node, and then the node gets an error of its own.
	 * <p>
	 * A run can have both: an internal error of the full run, and then a node that is still open at the end of the process.
	 * This node is failed without an error of its own, because the run record does not know which of the 2 reasons ended it.
	 */
	synchronized void end(RunState state, Instant endedAt, List<RunError> errors) {
		List<RunError> allErrors = hasADefect(errors) ? errors
				: ProcessEnded.withEachOpenNode(errors, nodes, acceptedFailures);
		nodes.replaceAll((alias, node) -> {
			RunNode ended = node.afterTheRun(endedAt);
			if (ended != node) {
				changed.add(alias);
			}
			return ended;
		});
		end = new End(state, endedAt, allErrors);
	}

	/** An internal error with an alias is only the error of its node, and this node has an end. */
	private static boolean hasADefect(List<RunError> errors) {
		return errors.stream().anyMatch(error -> error.alias() == null && INTERNAL_ERROR.equals(error.code()));
	}

	/**
	 * Gives the time of the next {@link #write}, which then has a sign of life when the last one is old. So the run record of
	 * an open run without a change of a node also shows that the process is alive. The caller of the write calls this method
	 * directly before it, on the same thread.
	 */
	synchronized void writeAt(Instant time) {
		now = time;
	}

	/**
	 * Writes the changes that the run record does not have yet, in 1 operation of the database. Without a change and with a
	 * young sign of life, it sends nothing. The first successful write has each node, because the run record has none before
	 * it. After a failure, the changes stay for the next call. Such a write possibly changed the run record, and the next one
	 * has the same values again, or later ones.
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
		if (closed || startIsStored && end == null && changed.isEmpty() && !needsASignOfLife()) {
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

	private boolean needsASignOfLife() {
		return !now.isBefore(lastSignOfLife.plus(SignOfLife.INTERVAL));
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
		lastSignOfLife = now;
		keepUpToDate(now);
		closed = !stored || written.end() != null;
		return isComplete();
	}

	/**
	 * Keeps that the run record had each change of the run. The object knows this itself only for a successful write. For a
	 * run without a change, the caller must know that the database answers.
	 *
	 * @param time the time of the question to the database; an earlier time than the last one changes nothing
	 */
	synchronized void keepUpToDate(Instant time) {
		if (time.isAfter(upToDateAt)) {
			upToDateAt = time;
		}
	}

	private synchronized boolean isComplete() {
		return closed && end != null;
	}

	/**
	 * @return {@code true} for an open run whose run record refused a write, so it shows an end already, and for an open run
	 *         whose run record was not up to date for a long time, so it shows an end soon
	 */
	synchronized boolean isCutOffAt(Instant time) {
		return end == null && (closed || !time.isBefore(upToDateAt.plus(SignOfLife.LONGEST_TIME_OUT_OF_DATE)));
	}

	/**
	 * @param aliases the alias of each node with a change since the last write
	 * @param nodes   the nodes of the write
	 * @param end     the end of the run; {@code null} for a run that did not end
	 */
	private record Unwritten(Set<String> aliases, ChangedNodes nodes, End end) {

	}

	/**
	 * @param errors the reasons of a failed run, or the errors of a stopped run after its stop, and then the errors of the
	 *               nodes whose failure did not stop the run
	 */
	private record End(RunState state, Instant endedAt, List<RunError> errors) {

	}

}
