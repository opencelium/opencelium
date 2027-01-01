package io.opencelium.execution.engine.flow;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import io.opencelium.common.transport.CurrentRounds;
import io.opencelium.common.transport.IfBranch;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.NodeEndState;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RequestCounts;
import io.opencelium.common.transport.RunReports;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.engine.shared.InternalErrors;
import io.opencelium.execution.path.Pauses;

/**
 * After a stop or an error that stops the run, no new node and no new round starts, but nothing interrupts an open
 * request or script: nobody knows if the external system already did its work. So the flow ends only after each open
 * node.
 */
public final class Flow {

	/**
	 * All runs share the connections and the memory of the application. An IF or a LOOP with a script counts
	 * too, because it holds the values of its inputs while it waits for the script engine.
	 */
	private static final int MAX_OPEN_NODES = 20;

	private final String run;

	private final NodeExecution nodes;

	private final ConditionCalculation conditions;

	private final LoopExecution loops;

	private final RunReports reports;

	private final ThreadFactory threads;

	private final StopSign stop;

	private final ConnectorTurns turns;

	/** Fair, so that no node waits until the end of all others. */
	private final Semaphore openNodes = new Semaphore(MAX_OPEN_NODES, true);

	/** Set before the walk, so that each thread of the walk sees it. */
	private FinishedWork finished = FinishedWork.NONE;

	public Flow(String run, NodeExecution nodes, ConditionCalculation conditions, LoopExecution loops,
			RunReports reports, ThreadFactory threads, StopSign stop, ConnectorTurns turns) {
		this.run = run;
		this.nodes = nodes;
		this.conditions = conditions;
		this.loops = loops;
		this.reports = reports;
		this.threads = threads;
		this.stop = stop;
		this.turns = turns;
	}

	/** Only before {@link #walk}: the walk then skips these nodes, and the run has their errors. */
	public void skip(FinishedWork earlier) {
		finished = earlier;
		if (!earlier.errors().isEmpty()) {
			stop.fail(earlier.errors());
		}
		earlier.acceptedErrors().forEach(stop::addAcceptedError);
	}

	public FlowEnd walk(List<OrderEntry> order) {
		walkOnThisThread(pauses -> execute(order, CurrentRounds.NONE, pauses));
		return stop.end();
	}

	private boolean walkOnThisThread(Predicate<Pauses> walk) {
		try {
			return walk.test(new Pauses());
		}
		catch (RuntimeException | Error defect) {
			failTheRun(defect);
			return false;
		}
	}

	/**
	 * Tells if each entry had its usual result. The stop sign cannot tell this: another branch or another round can
	 * have set it. After an entry without its usual result, the walk still looks at the next one, because only this
	 * look counts as a prevented entry.
	 */
	private boolean execute(List<OrderEntry> entries, CurrentRounds rounds, Pauses pauses) {
		boolean complete = true;
		for (OrderEntry entry : entries) {
			NodeInRounds node = new NodeInRounds(entry.alias(), rounds.numbers());
			boolean ended = finished.nodes().contains(node);
			if (!ended && stop.preventsTheNextEntry()) {
				return false;
			}
			complete &= switch (entry) {
				case OrderEntry.Step _, OrderEntry.Script _ -> ended || executeNode(entry.alias(), rounds);
				case OrderEntry.If decision -> ended ? executeTheBranch(decision, node, rounds, pauses)
						: executeIf(decision, rounds, pauses);
				case OrderEntry.Parallel parallel -> executeParallel(parallel, ended, rounds, pauses);
				case OrderEntry.Loop loop -> ended || executeLoop(loop, node, rounds, pauses);
			};
			pauses.letOtherRunsWork();
		}
		return complete;
	}

	private boolean executeNode(String alias, CurrentRounds rounds) {
		NodePlace place = new NodePlace(openNodes, stop);
		NodeTurn turn = new NodeTurn(() -> turns.nextRequestOf(alias), place, stop);
		try {
			// Before the place, because else the requests to 1 slow system would hold the places of the run.
			if (!turn.takeBeforeTheStart()) {
				// Only this look counts the node as prevented.
				stop.preventsTheNextEntry();
				return false;
			}
			return inAPlace(place, () -> executeInItsPlace(alias, rounds, place, turn), false);
		}
		finally {
			turn.end();
		}
	}

	private boolean executeInItsPlace(String alias, CurrentRounds rounds, NodePlace place, NodeTurn turn) {
		reports.nodeStarted(run, alias, rounds);
		return switch (outcomeOf(alias, rounds, place, turn)) {
			case NodeOutcome.Done(Integer statusCode, int repeats, RequestCounts requests) -> {
				reportTheEnd(alias, NodeEndState.DONE, statusCode, repeats, requests, rounds);
				yield true;
			}
			case NodeOutcome.FailedAndContinues(Integer statusCode, List<ReportedError> errors, int repeats,
					RequestCounts requests) -> {
				failAndContinue(alias, statusCode, errors, repeats, requests, rounds);
				yield true;
			}
			case NodeOutcome.Failed(Integer statusCode, List<ReportedError> errors, int repeats,
					RequestCounts requests) -> {
				fail(alias, statusCode, errors, repeats, requests, rounds);
				yield false;
			}
			case NodeOutcome.Stopped(Integer statusCode, int repeats, RequestCounts requests) -> {
				endWithoutAResult(alias, statusCode, repeats, requests, rounds);
				yield false;
			}
		};
	}

	/**
	 * Gives the place back before the entries in a block execute: an IF, a Parallel or a LOOP that holds a place during
	 * its entries could wait for all time for the places of the nodes in them.
	 */
	private <T> T inAPlace(NodePlace place, Supplier<T> node, T whenPrevented) {
		place.take();
		try {
			return stop.preventsTheNextEntry() ? whenPrevented : node.get();
		}
		catch (RuntimeException | Error defect) {
			// Before the release, so that the next node that gets the place sees the sign. The caller makes the error.
			stop.set();
			throw defect;
		}
		finally {
			place.giveBack();
		}
	}

	/** No branch for an IF that ended without a truth value. */
	private boolean executeTheBranch(OrderEntry.If decision, NodeInRounds node, CurrentRounds rounds,
			Pauses pauses) {
		IfBranch branch = finished.branches().get(node);
		return branch == null || execute(branch == IfBranch.THEN ? decision.then() : decision.otherwise(), rounds, pauses);
	}

	private boolean executeIf(OrderEntry.If decision, CurrentRounds rounds, Pauses pauses) {
		Optional<List<OrderEntry>> branch = conditions.runsAScript(decision.alias())
				? inAPlace(new NodePlace(openNodes, stop), () -> branchOf(decision, rounds), Optional.empty())
				: branchOf(decision, rounds);
		return branch.isPresent() && execute(branch.get(), rounds, pauses);
	}

	/** Empty without a truth value, and not an empty list: a branch without an entry is a usual result. */
	private Optional<List<OrderEntry>> branchOf(OrderEntry.If decision, CurrentRounds rounds) {
		String alias = decision.alias();
		reports.nodeStarted(run, alias, rounds);
		switch (outcomeOf(decision, rounds)) {
			case ConditionOutcome.Calculated(boolean value) -> {
				reports.nodeEnded(new NodeEndReport(run, alias, NodeEndState.DONE, null,
						value ? IfBranch.THEN : IfBranch.ELSE, rounds));
				return Optional.of(value ? decision.then() : decision.otherwise());
			}
			case ConditionOutcome.Failed(List<ReportedError> errors) -> fail(alias, null, errors, 0, null, rounds);
			case ConditionOutcome.Stopped() -> endWithoutAResult(alias, null, 0, null, rounds);
		}
		return Optional.empty();
	}

	private boolean executeParallel(OrderEntry.Parallel parallel, boolean ended, CurrentRounds rounds,
			Pauses pauses) {
		if (!ended) {
			reports.nodeStarted(run, parallel.alias(), rounds);
			reportTheEnd(parallel.alias(), NodeEndState.DONE, null, 0, null, rounds);
		}
		List<Predicate<Pauses>> branches = new ArrayList<>(parallel.branches().size());
		for (List<OrderEntry> entries : parallel.branches()) {
			branches.add(ownPauses -> execute(entries, rounds, ownPauses));
		}
		return walkTogether(branches, pauses);
	}

	private boolean walkTogether(List<Predicate<Pauses>> walks, Pauses pauses) {
		List<WalkThread> open = new ArrayList<>(walks.size());
		boolean complete = true;
		try {
			for (Predicate<Pauses> walk : walks) {
				WalkThread thread = new WalkThread(() -> walkOnThisThread(walk));
				// Before the start, so that the wait knows each walk that executes.
				open.add(thread);
				thread.start(threads);
				pauses.letOtherRunsWork();
			}
		}
		catch (RuntimeException | Error noThread) {
			complete = false;
			// Before the wait, so that the walks that started begin no new node and no new round.
			failTheRun(noThread);
		}
		finally {
			// By the index, because an iterator needs memory, and each walk must get its wait.
			for (int i = 0; i < open.size(); i++) {
				open.get(i).awaitTheEnd();
			}
		}
		for (WalkThread thread : open) {
			complete &= thread.isComplete();
			// A walk has an exception only when the JVM had no memory for the internal error of the walk.
			thread.failure().ifPresent(this::failTheRun);
		}
		return complete;
	}

	private boolean executeLoop(OrderEntry.Loop loop, NodeInRounds node, CurrentRounds around, Pauses pauses) {
		String alias = loop.alias();
		FinishedWork.OpenLoop earlier = finished.loops().get(node);
		// A LOOP of an earlier process has its list, and the run reported its start already.
		Optional<LoopStart.Rounds> rounds = earlier != null ? Optional.of(earlier.rounds()) : loops.runsAScript(alias)
				? inAPlace(new NodePlace(openNodes, stop), () -> roundsOf(alias, around), Optional.empty())
				: roundsOf(alias, around);
		if (rounds.isEmpty()) {
			return false;
		}
		Set<Integer> ended = earlier == null ? Set.of() : earlier.ended();
		boolean complete = executeRounds(loop, rounds.get(), ended, around, pauses);
		loops.ended(alias, around.numbers());
		if (complete) {
			reportTheEnd(alias, NodeEndState.DONE, null, 0, null, around);
		}
		else {
			reportTheStop(alias, null, 0, null, around);
		}
		return complete;
	}

	/** Empty without a list, and not 0 rounds: a list without an element is a usual result. */
	private Optional<LoopStart.Rounds> roundsOf(String loop, CurrentRounds around) {
		reports.nodeStarted(run, loop, around);
		switch (startOf(loop, around)) {
			case LoopStart.Rounds rounds -> {
				reports.loopHasRounds(run, loop, around, rounds.number());
				return Optional.of(rounds);
			}
			case LoopStart.Failed(List<ReportedError> errors) -> fail(loop, null, errors, 0, null, around);
			case LoopStart.Stopped() -> endWithoutAResult(loop, null, 0, null, around);
		}
		return Optional.empty();
	}

	private boolean executeRounds(OrderEntry.Loop loop, LoopStart.Rounds rounds, Set<Integer> ended,
			CurrentRounds around, Pauses pauses) {
		AtomicInteger next = new AtomicInteger();
		Predicate<Pauses> walk = ownPauses -> executeTheNextRounds(loop, rounds.number(), ended, next, around, ownPauses);
		int open = rounds.number() - ended.size();
		return walkTogether(Collections.nCopies(Math.min(open, rounds.concurrency()), walk), pauses);
	}

	private boolean executeTheNextRounds(OrderEntry.Loop loop, int rounds, Set<Integer> ended, AtomicInteger next,
			CurrentRounds around, Pauses pauses) {
		boolean complete = true;
		for (int number = next.getAndIncrement(); number < rounds; number = next.getAndIncrement()) {
			if (ended.contains(number)) {
				continue;
			}
			// Without this call, a run whose last entry is the LOOP would not know that the stop prevented a round.
			// Only when a round remains, because a stop that prevents nothing does not change the end state of the run.
			if (stop.preventsTheNextEntry()) {
				return false;
			}
			complete &= executeRound(loop, around.inRound(loop.alias(), number), pauses);
			pauses.letOtherRunsWork();
		}
		return complete;
	}

	private boolean executeRound(OrderEntry.Loop loop, CurrentRounds round, Pauses pauses) {
		boolean complete = execute(loop.body(), round, pauses);
		if (complete) {
			loops.roundEnded(loop.alias(), round.numbers());
			reports.roundEnded(run, loop.alias(), round);
		}
		return complete;
	}

	private void failTheRun(Throwable defect) {
		// First, because the error needs memory and a line in the application log.
		stop.set();
		stop.fail(List.of(InternalErrors.ofRun(run, defect)));
	}

	private void fail(String alias, Integer statusCode, List<ReportedError> errors, int repeats, RequestCounts requests,
			CurrentRounds rounds) {
		// Before the report, so that the sign is set for each look after the report of the failed node.
		stop.fail(errors.stream().map(error -> error.inRounds(rounds.numbers())).toList());
		reportTheEnd(alias, NodeEndState.FAILED, statusCode, repeats, requests, rounds);
	}

	private void failAndContinue(String alias, Integer statusCode, List<ReportedError> errors, int repeats,
			RequestCounts requests, CurrentRounds rounds) {
		errors.forEach(error -> stop.addAcceptedError(error.inRounds(rounds.numbers())));
		reportTheEnd(alias, NodeEndState.FAILED, statusCode, repeats, requests, rounds);
	}

	private void endWithoutAResult(String alias, Integer statusCode, int repeats, RequestCounts requests,
			CurrentRounds rounds) {
		stop.preventedTheResultOfANode();
		reportTheStop(alias, statusCode, repeats, requests, rounds);
	}

	private void reportTheStop(String alias, Integer statusCode, int repeats, RequestCounts requests,
			CurrentRounds rounds) {
		if (!stop.leavesTheNodeOpen()) {
			reportTheEnd(alias, NodeEndState.STOPPED, statusCode, repeats, requests, rounds);
		}
	}

	private void reportTheEnd(String alias, NodeEndState state, Integer statusCode, int repeats, RequestCounts requests,
			CurrentRounds rounds) {
		reports.nodeEnded(new NodeEndReport(run, alias, state, statusCode, null, rounds, repeats, requests));
	}

	private NodeOutcome outcomeOf(String alias, CurrentRounds rounds, NodePlace place, NodeTurn turn) {
		return resultOf(alias, () -> nodes.execute(alias, rounds.numbers(), place::waitBeforeTheNextTry, turn),
				() -> new NodeOutcome.Stopped(null), error -> new NodeOutcome.Failed(null, List.of(error)));
	}

	private ConditionOutcome outcomeOf(OrderEntry.If decision, CurrentRounds rounds) {
		return resultOf(decision.alias(), () -> conditions.calculate(decision, rounds.numbers()),
				ConditionOutcome.Stopped::new, ConditionOutcome.Failed::new);
	}

	private LoopStart startOf(String loop, CurrentRounds around) {
		return resultOf(loop, () -> loops.start(loop, around.numbers()), LoopStart.Stopped::new,
				error -> new LoopStart.Failed(List.of(error)));
	}

	private <T> T resultOf(String alias, Supplier<T> work, Supplier<T> stopped, Function<ReportedError, T> failed) {
		try {
			return work.get();
		}
		catch (RuntimeException | Error defect) {
			return stop.hasEndedBeforeItsNodes() ? stopped.get()
					: failed.apply(InternalErrors.ofNode(run, alias, defect));
		}
	}

}
