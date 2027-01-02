package io.opencelium.core.monitoring.record;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.IfBranch;
import io.opencelium.common.transport.RequestCounts;
import io.opencelium.core.monitoring.NodeRequests;
import io.opencelium.core.monitoring.NodeState;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.monitoring.RunNode;
import io.opencelium.core.monitoring.RunState;

/** No thread holds the lock of this object during a write, because the reports of the engine need the lock. */
final class StartedRun {

	/**
	 * The database looks for each named node in the sequence of all nodes: in a run with 80,000 nodes, some thousand
	 * names need seconds, but a write of all nodes needs less than 0.1 seconds.
	 */
	private static final int MOST_NAMED_NODES = 100;

	/**
	 * The OpenCelium user chooses the names, and Spring Data examines each part of a name that starts with a capital
	 * letter: 100 names with 100 characters need 0.2 to 0.4 seconds of the processor, again at a short interval. A
	 * write of all nodes does not examine them in this way.
	 */
	private static final int MOST_NAMED_CHARACTERS = 2_000;

	private static final String INTERNAL_ERROR = "internal-error";

	private final String run;

	private final Instant startedAt;

	private final Map<String, RunNode> nodes = new LinkedHashMap<>();

	private Set<String> changed = new HashSet<>();

	/** By the outermost LOOP around the nodes, because these nodes get their last state only at its end. */
	private final Map<String, Set<String>> nodesOfOpenLoops = new HashMap<>();

	private End end;

	private boolean startIsStored;

	private boolean closed;

	private Instant lastSignOfLife;

	private Instant upToDateAt;

	private Instant now;

	private final Duration longestDowntime;

	StartedRun(String run, Instant startedAt, List<String> aliases, Duration longestDowntime) {
		this.run = run;
		this.longestDowntime = longestDowntime;
		this.startedAt = startedAt;
		this.lastSignOfLife = startedAt;
		this.upToDateAt = startedAt;
		this.now = startedAt;
		aliases.forEach(alias -> nodes.put(alias, RunNode.NOT_STARTED));
	}

	synchronized void nodeStarted(String alias, Instant at) {
		change(alias, _ -> RunNode.runningSince(at));
	}

	synchronized void nodeEnded(String alias, NodeState state, @Nullable Integer statusCode, @Nullable IfBranch branch,
			int repeats, @Nullable RequestCounts requests, Instant at) {
		change(alias, node -> node.ended(state, at, statusCode, branch, repeats, NodeRequests.sum(null, requests)));
		Set<String> inTheLoop = nodesOfOpenLoops.remove(alias);
		if (inTheLoop != null) {
			inTheLoop.forEach(inner -> change(inner, RunNode::afterItsLoop));
		}
	}

	synchronized void executionStarted(String alias, String outermostLoop, Instant at) {
		changeInALoop(alias, outermostLoop, node -> node.withAStartedExecution(at));
	}

	synchronized void executionEnded(String alias, String outermostLoop, NodeState state, int repeats,
			@Nullable RequestCounts requests, Instant at) {
		changeInALoop(alias, outermostLoop, node -> node.withAnEndedExecution(state, at, repeats, requests));
	}

	synchronized void loopHasRounds(String loop, int number) {
		change(loop, node -> node.withMoreRounds(number));
	}

	synchronized void roundEnded(String loop) {
		change(loop, RunNode::withAnEndedRound);
	}

	private void changeInALoop(String alias, String outermostLoop, UnaryOperator<RunNode> change) {
		nodesOfOpenLoops.computeIfAbsent(outermostLoop, _ -> new HashSet<>()).add(alias);
		change(alias, change);
	}

	/** At the end of its process, a node can report later than its run. */
	private void change(String alias, UnaryOperator<RunNode> change) {
		if (end == null) {
			nodes.put(alias, change.apply(nodes.get(alias)));
			changed.add(alias);
		}
	}

	/**
	 * With an internal error of the full run, an open node fails without an error of its own: the run record does not
	 * know if the defect or the end of the process ended it.
	 */
	synchronized void end(RunState state, Instant endedAt, List<RunError> errors, List<RunError> acceptedErrors) {
		List<RunError> allErrors = ProcessEnded.withEachOpenNode(errors, hasADefect(errors) ? Map.of() : nodes,
				acceptedErrors);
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
	 * The time directly before the write, not the one of its answer: after a slow write, the process would else stop a
	 * cut-off run only when a read already shows it as failed.
	 */
	synchronized void writeAt(Instant time) {
		now = time;
	}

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

	/**
	 * The database possibly has the change already, because only its answer was lost. So a write must have complete
	 * values and never an increment, for example of a count.
	 */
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

	synchronized void keepUpToDate(Instant time) {
		if (time.isAfter(upToDateAt)) {
			upToDateAt = time;
		}
	}

	private synchronized boolean isComplete() {
		return closed && end != null;
	}

	synchronized boolean isCutOffAt(Instant time) {
		return end == null && (closed || !time.isBefore(
				upToDateAt.plus(longestDowntime).minus(SignOfLife.TIME_BEFORE_THE_END_OF_THE_DOWNTIME)));
	}

	private record Unwritten(Set<String> aliases, ChangedNodes nodes, End end) {

	}

	private record End(RunState state, Instant endedAt, List<RunError> errors) {

	}

}
