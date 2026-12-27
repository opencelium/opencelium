package io.opencelium.execution.engine.flow;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.function.Supplier;

import io.opencelium.common.transport.IfBranch;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.NodeEndState;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunReports;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.engine.shared.InternalErrors;
import io.opencelium.execution.path.Pauses;

/**
 * The flow of 1 run: it walks through the order of the workflow, and it decides the state of each node and the end state of
 * the run. An object is for 1 walk.
 * <ul>
 * <li>The entries of a list execute in sequence, each one after the end of the entry before it.</li>
 * <li>An IF calculates its condition, and then the entries of 1 of its 2 branches execute.</li>
 * <li>A Parallel gives each of its branches a thread of its own, and the next entry waits for the end of all of them.</li>
 * </ul>
 * After a failed request that the OpenCelium user accepts, the node is failed, and the flow continues with the next entry.
 * <p>
 * The first other error stops the full run, also when it is in 1 branch of a Parallel: no new node starts in any branch.
 * Nothing interrupts an open request, because nobody knows if the external system already did its work, and nothing
 * interrupts an open script. A node that is open then gets its usual result, and the run ends after it. But a node that has
 * 1 more request to send, that still calculates or whose script did not start, is stopped. The same applies to an IF whose
 * script gives a truth value after the error. An OpenCelium user, the process and the end of the longest run time can stop
 * the run too, and the same applies then.
 * <p>
 * An order can have very many entries that wait for nothing, for example each IF with a small condition. So each thread of
 * the flow gives the threads of the other runs time between 2 entries, but not more often than each millisecond.
 * <p>
 * A Parallel can have very many branches, but all runs share the connections and the memory of the application. So only
 * {@value #MAX_OPEN_NODES} nodes of the run are open at the same time, and the next one waits for the end of one of them.
 * A script node counts too, and also an IF whose condition is a script: while such a node waits for the script engine, it
 * already holds the values of its inputs. The IF counts only until the end of its condition, and not during its branch.
 */
public final class Flow {

	/** Sufficient for the branches of a usual workflow, and only a small part of the connections of an application. */
	private static final int MAX_OPEN_NODES = 20;

	private static final List<OrderEntry> NO_BRANCH = List.of();

	private final String run;

	private final NodeExecution nodes;

	private final ConditionCalculation conditions;

	private final RunReports reports;

	private final ThreadFactory threads;

	private final StopSign stop;

	/** Fair, so that no node waits until the end of all others. */
	private final Semaphore openNodes = new Semaphore(MAX_OPEN_NODES, true);

	/**
	 * @param run        the run ID, for the reports and for the application log
	 * @param nodes      executes each node of the run that sends a request, and each script node
	 * @param conditions calculates the condition of each IF of the run
	 * @param reports    gets the start and the end of each node. The branches of a Parallel report at the same time.
	 * @param threads    makes 1 thread for each branch of a Parallel
	 * @param stop       the stop sign of the run, which the caller can set at each time, also before the walk. The flow sets it
	 *                   at the first error that stops the run. The nodes and the conditions use its
	 *                   {@link StopSign#ofTheRequests()}.
	 */
	public Flow(String run, NodeExecution nodes, ConditionCalculation conditions, RunReports reports,
			ThreadFactory threads, StopSign stop) {
		this.run = run;
		this.nodes = nodes;
		this.conditions = conditions;
		this.reports = reports;
		this.threads = threads;
		this.stop = stop;
	}

	/**
	 * Executes the order and returns after the end of each node that started, also of the nodes on other threads. A run with
	 * an error that stops it is failed. It has this error, and also the errors of each node that was open at that moment, up
	 * to the most errors of a run. A run that an OpenCelium user stopped before such an error is stopped, and it has the
	 * errors of the nodes that were open at the stop. A run that its process or its longest run time stopped before such an
	 * error is failed with the error of this stop, and then it has the errors of these nodes. But when the stop prevented
	 * nothing, the run is completed or failed as without it.
	 * <p>
	 * A failed request that the OpenCelium user accepts does not change the end state. Its error comes after all others, also
	 * in a completed run.
	 * <p>
	 * An IF is done after its condition, and a Parallel immediately, so an error in one of their entries belongs only to the
	 * node of this entry.
	 * <p>
	 * An exception or an error of the JVM is an internal error with the code {@code internal-error}. In the execution of a
	 * node and in the calculation of a condition, it is the error of this node. In each other place, for example at the start
	 * of the thread of a branch, it is an error of the full run. The application log gets the error ID, the run ID, and the
	 * class and the lines of the exception. The text of the exception can hold a value of the run, so neither the log nor the
	 * error has it. A LOOP is such an internal error too, because the caller starts no run with one.
	 *
	 * @param order the order of the workflow
	 * @return the end of the run
	 */
	public FlowEnd walk(List<OrderEntry> order) {
		walkOnThisThread(order);
		return stop.end();
	}

	/** The full work of 1 thread of the run: the order of the workflow, or 1 branch of a Parallel. */
	private void walkOnThisThread(List<OrderEntry> entries) {
		try {
			execute(entries, new Pauses());
		}
		catch (RuntimeException | Error defect) {
			failTheRun(defect);
		}
	}

	/** The recursion is as deep as the blocks of the order, and each branch of a Parallel starts with an empty stack. */
	private void execute(List<OrderEntry> entries, Pauses pauses) {
		for (OrderEntry entry : entries) {
			if (stop.preventsTheNextEntry()) {
				return;
			}
			switch (entry) {
				case OrderEntry.Step _, OrderEntry.Script _ -> executeNode(entry.alias());
				case OrderEntry.If decision -> execute(branchOf(decision), pauses);
				case OrderEntry.Parallel parallel -> executeParallel(parallel, pauses);
				case OrderEntry.Loop _ -> throw new IllegalStateException(
						"The node " + entry.alias() + " is a LOOP, and the flow executes none.");
			}
			pauses.letOtherRunsWork();
		}
	}

	private void executeNode(String alias) {
		inAPlace(() -> {
			reports.nodeStarted(run, alias);
			switch (outcomeOf(alias)) {
				case NodeOutcome.Done(Integer statusCode) ->
					reports.nodeEnded(new NodeEndReport(run, alias, NodeEndState.DONE, statusCode));
				case NodeOutcome.Failed(Integer statusCode, List<ReportedError> errors) -> fail(alias, statusCode, errors);
				case NodeOutcome.FailedAndContinues(Integer statusCode, ReportedError error) ->
					failAndContinue(alias, statusCode, error);
				case NodeOutcome.Stopped(Integer statusCode) -> endWithoutAResult(alias, statusCode);
			}
			return NO_BRANCH;
		});
	}

	/**
	 * Waits for a free place, and then executes a node that sends a request or runs a script. The wait is before the report
	 * of the start, so a node that waits did not start, and it never starts when the run stops during its wait.
	 * <p>
	 * The place is free again before the entries of a selected branch execute, and a Parallel takes none. An IF or a
	 * Parallel that holds a place during its branches could wait for all time for the places of the nodes in them.
	 *
	 * @param node reports the start of the node, executes it, reports its end, and gives the selected branch
	 * @return the entries of the branch that the node selected; empty for a node without a branch, and for one that did not
	 *         start
	 */
	private List<OrderEntry> inAPlace(Supplier<List<OrderEntry>> node) {
		openNodes.acquireUninterruptibly();
		try {
			return stop.preventsTheNextEntry() ? NO_BRANCH : node.get();
		}
		catch (RuntimeException | Error defect) {
			// Before the release, so that the next node that gets the place sees the sign. The caller makes the error.
			stop.set();
			throw defect;
		}
		finally {
			openNodes.release();
		}
	}

	/** @return the entries of the branch that the condition selects; empty for an IF without a truth value */
	private List<OrderEntry> branchOf(OrderEntry.If decision) {
		return conditions.runsAScript(decision.alias()) ? inAPlace(() -> executeIf(decision)) : executeIf(decision);
	}

	/** Executes only the IF itself, and gives the branch that executes after it. */
	private List<OrderEntry> executeIf(OrderEntry.If decision) {
		String alias = decision.alias();
		reports.nodeStarted(run, alias);
		switch (outcomeOf(decision)) {
			case ConditionOutcome.Calculated(boolean value) -> {
				reports.nodeEnded(new NodeEndReport(run, alias, NodeEndState.DONE, null,
						value ? IfBranch.THEN : IfBranch.ELSE, false));
				return value ? decision.then() : decision.otherwise();
			}
			case ConditionOutcome.Failed(List<ReportedError> errors) -> fail(alias, null, errors);
			case ConditionOutcome.Stopped() -> endWithoutAResult(alias, null);
		}
		return NO_BRANCH;
	}

	/**
	 * Starts all branches and waits for the end of each branch that started, also when a later one gets no thread. Nothing
	 * ends this wait before that, because the run must not end before its open requests and scripts.
	 */
	private void executeParallel(OrderEntry.Parallel parallel, Pauses pauses) {
		reports.nodeStarted(run, parallel.alias());
		reports.nodeEnded(new NodeEndReport(run, parallel.alias(), NodeEndState.DONE, null));
		List<BranchThread> branches = new ArrayList<>(parallel.branches().size());
		try {
			for (List<OrderEntry> entries : parallel.branches()) {
				BranchThread branch = new BranchThread(() -> walkOnThisThread(entries));
				// Before the start, so that the wait knows each branch that executes.
				branches.add(branch);
				branch.start(threads);
				pauses.letOtherRunsWork();
			}
		}
		catch (RuntimeException | Error noThread) {
			// Before the wait, so that the branches that started begin no new node.
			failTheRun(noThread);
		}
		finally {
			// By the index, because an iterator needs memory. The next branch must get its wait in each case.
			for (int i = 0; i < branches.size(); i++) {
				branches.get(i).awaitTheEnd();
			}
		}
		// A branch has an exception only when the JVM had no memory for the internal error of the branch.
		branches.forEach(branch -> branch.failure().ifPresent(this::failTheRun));
	}

	/**
	 * Makes a fault outside the action of a node an error of the full run. The error needs memory and a line in the
	 * application log, so the stop sign comes first.
	 */
	private void failTheRun(Throwable defect) {
		stop.set();
		stop.fail(List.of(InternalErrors.ofRun(run, defect)));
	}

	/** Sets the stop sign before the report, so that each look at the sign after the report of the failed node sees it. */
	private void fail(String alias, Integer statusCode, List<ReportedError> errors) {
		stop.fail(errors);
		reports.nodeEnded(new NodeEndReport(run, alias, NodeEndState.FAILED, statusCode));
	}

	/** Sets no stop sign, so the next entry starts, except when the run already stops for another reason. */
	private void failAndContinue(String alias, Integer statusCode, ReportedError error) {
		stop.addAcceptedError(error);
		reports.nodeEnded(new NodeEndReport(run, alias, NodeEndState.FAILED, statusCode, null, true));
	}

	/** Ends a node that started, and that the stop of the run ended before its result. */
	private void endWithoutAResult(String alias, Integer statusCode) {
		stop.preventedTheResultOfANode();
		reports.nodeEnded(new NodeEndReport(run, alias, NodeEndState.STOPPED, statusCode));
	}

	private NodeOutcome outcomeOf(String alias) {
		try {
			return nodes.execute(alias);
		}
		catch (RuntimeException | Error defect) {
			if (stop.hasEndedBeforeItsNodes()) {
				return new NodeOutcome.Stopped(null);
			}
			return new NodeOutcome.Failed(null, List.of(InternalErrors.ofNode(run, alias, defect)));
		}
	}

	private ConditionOutcome outcomeOf(OrderEntry.If decision) {
		try {
			return conditions.calculate(decision);
		}
		catch (RuntimeException | Error defect) {
			if (stop.hasEndedBeforeItsNodes()) {
				return new ConditionOutcome.Stopped();
			}
			return new ConditionOutcome.Failed(InternalErrors.ofNode(run, decision.alias(), defect));
		}
	}

}
