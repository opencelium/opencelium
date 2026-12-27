package io.opencelium.core.dispatch.queue;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.monitoring.TurnDecision;
import io.opencelium.core.monitoring.WaitingRun;
import io.opencelium.core.workflow.WorkflowsForRuns;

/**
 * Applies the choice for the second start to the turns of the current tenant: a workflow with this choice has only 1 open
 * run at a time. The choice is the one of the last saved version of the workflow, so a change also applies to the runs that
 * already wait.
 * <p>
 * 2 steps keep the rule. The search for the next run leaves out each such workflow with an open run, also with a run that got
 * its turn before the workflow had the choice. In this process, a run in its turn counts as an open one, although the
 * database does not show its turn yet. Then the turn reserves the workflow. So when 2 core instances find 2 runs of the same
 * workflow at the same time, the database refuses the second turn, and its run waits as before.
 * <p>
 * With the choice {@code skip}, a run has the reservation already from its start on. It keeps it at its turn, and it gets its
 * turn before the older runs of the same workflow that wait since another choice.
 */
@Component
final class SecondStartRule {

	private final RunService runs;

	private final WorkflowsForRuns workflows;

	SecondStartRule(RunService runs, WorkflowsForRuns workflows) {
		this.runs = runs;
		this.workflows = workflows;
	}

	/**
	 * Finds the run that waits longest of all runs that need not wait for their own workflow.
	 *
	 * @param inTheirTurn the runs of the current tenant that this process gives a turn at this moment
	 * @return the run for {@link #giveTurn}; nothing when no other run of the current tenant can get a turn now
	 */
	Optional<WaitingRun> findNext(Set<WaitingRun> inTheirTurn) {
		Set<String> withAnOpenRun = new HashSet<>(runs.findWorkflowsWithAnOpenRun());
		inTheirTurn.forEach(run -> withAnOpenRun.add(run.workflowKey()));
		return runs.findNextWaiting(inTheirTurn.stream().map(WaitingRun::run).collect(Collectors.toUnmodifiableSet()),
				workflows.findWithOnlyOneOpenRun(withAnOpenRun));
	}

	/**
	 * Gives the run its turn, with the reservation of its workflow when the workflow permits only 1 open run at this moment.
	 */
	TurnDecision giveTurn(WaitingRun run) {
		boolean onlyOne = !workflows.findWithOnlyOneOpenRun(Set.of(run.workflowKey())).isEmpty();
		return onlyOne ? runs.giveTurnWithReservation(run) : TurnDecision.of(runs.giveTurn(run.run()));
	}

}
