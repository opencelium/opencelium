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
 * The search also leaves out a workflow whose open run has no reservation, because it got its turn before the workflow
 * had the choice. The reservation at the turn then decides between 2 core instances that found 2 runs at the same time.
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
	 * {@code true} also for a run that {@link #findNext} leaves out: without the entry of the tenant, no core instance
	 * looks for this run until the next start of the tenant.
	 */
	boolean hasAWaitingRun() {
		return runs.countWaiting(1) > 0;
	}

	TurnDecision giveTurn(WaitingRun run) {
		boolean onlyOne = !workflows.findWithOnlyOneOpenRun(Set.of(run.workflowKey())).isEmpty();
		OptionalInt mostOpenRuns = limit.mostOpenRuns();
		return onlyOne || mostOpenRuns.isPresent() ? runs.giveTurnWithReservations(run, onlyOne, mostOpenRuns)
				: TurnDecision.of(runs.giveTurn(run.run()));
	}

}
