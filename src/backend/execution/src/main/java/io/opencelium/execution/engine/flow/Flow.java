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
 * After a stop or an error that stops the run, no new node starts, but nothing interrupts an open request or script:
 * nobody knows if the external system already did its work. So the flow ends only after each open node.
 */
public final class Flow {

	/**
	 * All runs share the connections and the memory of the application. An IF with a script counts too, because it
	 * holds the values of its inputs while it waits for the script engine.
	 */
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

	public Flow(String run, NodeExecution nodes, ConditionCalculation conditions, RunReports reports,
			ThreadFactory threads, StopSign stop) {
		this.run = run;
		this.nodes = nodes;
		this.conditions = conditions;
		this.reports = reports;
		this.threads = threads;
		this.stop = stop;
	}

	public Flow(String run, NodeExecution nodes, ConditionCalculation conditions, LoopExecution loops,
			RunReports reports, ThreadFactory threads, StopSign stop) {
		this(run, nodes, conditions, reports, threads, stop);
	}

	public FlowEnd walk(List<OrderEntry> order) {
		walkOnThisThread(order);
		return stop.end();
	}

	private void walkOnThisThread(List<OrderEntry> entries) {
		try {
			execute(entries, new Pauses());
		}
		catch (RuntimeException | Error defect) {
			failTheRun(defect);
		}
	}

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
	 * Gives the place back before the entries of a branch execute: an IF or a Parallel that holds a place during its
	 * branches could wait for all time for the places of the nodes in them.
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

	private List<OrderEntry> branchOf(OrderEntry.If decision) {
		return conditions.runsAScript(decision.alias()) ? inAPlace(() -> executeIf(decision)) : executeIf(decision);
	}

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
			// By the index, because an iterator needs memory, and each branch must get its wait.
			for (int i = 0; i < branches.size(); i++) {
				branches.get(i).awaitTheEnd();
			}
		}
		// A branch has an exception only when the JVM had no memory for the internal error of the branch.
		branches.forEach(branch -> branch.failure().ifPresent(this::failTheRun));
	}

	private void failTheRun(Throwable defect) {
		// First, because the error needs memory and a line in the application log.
		stop.set();
		stop.fail(List.of(InternalErrors.ofRun(run, defect)));
	}

	private void fail(String alias, Integer statusCode, List<ReportedError> errors) {
		// Before the report, so that the sign is set for each look after the report of the failed node.
		stop.fail(errors);
		reports.nodeEnded(new NodeEndReport(run, alias, NodeEndState.FAILED, statusCode));
	}

	private void failAndContinue(String alias, Integer statusCode, ReportedError error) {
		stop.addAcceptedError(error);
		reports.nodeEnded(new NodeEndReport(run, alias, NodeEndState.FAILED, statusCode, null, true));
	}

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
