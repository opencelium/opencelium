package io.opencelium.core.dispatch.queue;

import java.util.HashSet;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.monitoring.TurnDecision;
import io.opencelium.core.monitoring.WaitingRun;
import io.opencelium.core.workflow.WorkflowsForRuns;

/**
 * Decides which run of the current tenant can get its turn: it applies the choice for the second start, and the limit for the
 * open runs of the tenant. A workflow with the choice has only 1 open run at a time. The choice is the one of the last saved
 * version of the workflow, so a change also applies to the runs that already wait.
 * <p>
 * 2 steps keep the rule for the workflow. The search for the next run leaves out each such workflow with an open run, also
 * with a run that got its turn before the workflow had the choice. In this process, a run in its turn counts as an open one,
 * although the database does not show its turn yet. Then the turn reserves the workflow. So when 2 core instances find 2 runs
 * of the same workflow at the same time, the database refuses the second turn, and its run waits as before.
 * <p>
 * The limit of {@link TenantLimit} has the same 2 steps. The search finds no run while the tenant is at its limit, and a run
 * in its turn counts as an open one here too. So no younger run gets the last place before it. Then the turn reserves 1
 * place of the tenant. A run that waits for its own workflow uses no such place.
 * <p>
 * With the choice {@code skip}, a run has the reservation already from its start on. It keeps it at its turn, and it gets its
 * turn before the older runs of the same workflow that wait since another choice.
 */
@Component
final class SecondStartRule {

	private final RunService runs;

	private final WorkflowsForRuns workflows;

	private final TenantLimit limit;

	SecondStartRule(RunService runs, WorkflowsForRuns workflows, TenantLimit limit) {
		this.runs = runs;
		this.workflows = workflows;
		this.limit = limit;
	}

	/**
	 * Finds the run that waits longest of all runs that need not wait for their own workflow. Each run of a lost process gets
	 * its end before the limit applies, so it holds no place of the tenant.
	 *
	 * @param inTheirTurn the runs of the current tenant that this process gives a turn at this moment
	 * @return the run for {@link #giveTurn}; nothing when no other run of the current tenant can get a turn now
	 */
	Optional<WaitingRun> findNext(Set<WaitingRun> inTheirTurn) {
		Set<String> withAnOpenRun = new HashSet<>(runs.findWorkflowsWithAnOpenRun());
		Set<String> without = inTheirTurn.stream().map(WaitingRun::run).collect(Collectors.toUnmodifiableSet());
		OptionalInt mostOpenRuns = limit.mostOpenRuns();
		if (mostOpenRuns.isPresent() && !runs.hasAFreePlace(mostOpenRuns.getAsInt(), without)) {
			return Optional.empty();
		}
		inTheirTurn.forEach(run -> withAnOpenRun.add(run.workflowKey()));
		return runs.findNextWaiting(without, workflows.findWithOnlyOneOpenRun(withAnOpenRun));
	}

	/**
	 * Tells if a run of the current tenant waits for its turn, also a run that {@link #findNext} leaves out, because it must
	 * wait for its workflow or for a place of the tenant.
	 */
	boolean hasAWaitingRun() {
		return runs.countWaiting(1) > 0;
	}

	/**
	 * Gives the run its turn, with the reservation of its workflow when the workflow permits only 1 open run at this moment,
	 * and with the reservation of a place when a limit applies to the tenant.
	 */
	TurnDecision giveTurn(WaitingRun run) {
		boolean onlyOne = !workflows.findWithOnlyOneOpenRun(Set.of(run.workflowKey())).isEmpty();
		OptionalInt mostOpenRuns = limit.mostOpenRuns();
		return onlyOne || mostOpenRuns.isPresent() ? runs.giveTurnWithReservations(run, onlyOne, mostOpenRuns)
				: TurnDecision.of(runs.giveTurn(run.run()));
	}

}
