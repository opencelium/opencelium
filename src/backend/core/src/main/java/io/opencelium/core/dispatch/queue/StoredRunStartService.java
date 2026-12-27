package io.opencelium.core.dispatch.queue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.dispatch.RunStartResult;
import io.opencelium.core.dispatch.RunStartService;
import io.opencelium.core.dispatch.shared.RunLimitSettings;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.monitoring.RunView;
import io.opencelium.core.monitoring.StartedBy;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.workflow.WorkflowLookup;
import io.opencelium.core.workflow.WorkflowRevision;
import io.opencelium.core.workflow.WorkflowsForRuns;

/**
 * Starts a workflow: it keeps the run record of a run that waits, and wakes the {@link RunQueue}. The run record is the place
 * of the run in the queue, and the entry in {@link RunQueuesRepository} tells each core instance that the tenant has waiting
 * runs. So a restart of core or a lost wake loses no run. The service calculates the latest start time 1 time, from the time
 * of the request and from the setting {@value RunLimitSettings#MAX_WAIT_MINUTES}, so a later change of the setting does not
 * change it.
 * <p>
 * With the choice {@code skip} for its second start, a workflow gets no run while another one waits or is open. 2 steps keep
 * this rule. First, the service looks for such a run, which also finds a run that started before the workflow had the choice.
 * Then the write of the new run reserves the workflow. So of 2 starts at the same time, also in 2 core instances, the
 * database keeps only 1 run. The choice comes from the database 1 time for the 2 steps.
 * <p>
 * Before the write, the service compares the number of the waiting runs with the settings
 * {@value RunLimitSettings#MAX_WAITING} and {@value RunLimitSettings#MAX_WAITING_PER_WORKFLOW}. Each start reads them, so a
 * change applies without a restart. The comparison and the write are 2 steps without a lock: the limits only protect the run
 * queue from a very large number of runs, and a few more runs do no harm.
 */
@Service
final class StoredRunStartService implements RunStartService {

	private final WorkflowLookup workflows;

	private final WorkflowsForRuns secondStarts;

	private final UsernameLookup users;

	private final SettingReader settings;

	private final RunService runs;

	private final RunQueuesRepository runQueues;

	private final QueueSignal signal;

	private final CurrentTenant currentTenant;

	private final Clock clock;

	/**
	 * @param workflows    examines the access of the sender, and finds the workflow
	 * @param secondStarts gives the choice for the second start, only after this examination
	 */
	StoredRunStartService(WorkflowLookup workflows, WorkflowsForRuns secondStarts, UsernameLookup users,
			SettingReader settings, RunService runs, RunQueuesRepository runQueues, QueueSignal signal,
			CurrentTenant currentTenant, Clock clock) {
		this.workflows = workflows;
		this.secondStarts = secondStarts;
		this.users = users;
		this.settings = settings;
		this.runs = runs;
		this.runQueues = runQueues;
		this.signal = signal;
		this.currentTenant = currentTenant;
		this.clock = clock;
	}

	@Override
	public RunStartResult start(UserPrincipal sender, String key) {
		Instant requestedAt = clock.instant();
		return workflows.findForStart(sender, key)
			.map(workflow -> startOrRefuse(workflow, sender, requestedAt))
			.orElseGet(RunStartResult.NotFound::new);
	}

	/**
	 * Examines the choice for the second start before the limits of the run queue. Of the limits, the one of the tenant comes
	 * first. When the 2 limits are reached, the result thus names the limit that stops each workflow, and nobody tries another
	 * workflow in vain.
	 */
	private RunStartResult startOrRefuse(WorkflowRevision workflow, UserPrincipal sender, Instant requestedAt) {
		boolean onlyOneRun = secondStarts.permitsOnlyOneRun(workflow.key());
		if (onlyOneRun && runs.hasWaitingOrOpenRun(workflow.key())) {
			return new RunStartResult.Skipped();
		}
		int mostOfTheTenant = settings.integer(RunLimitSettings.MAX_WAITING);
		long waitingOfTheTenant = runs.countWaiting(mostOfTheTenant);
		if (waitingOfTheTenant >= mostOfTheTenant) {
			return new RunStartResult.QueueFull(RunLimitSettings.MAX_WAITING, mostOfTheTenant);
		}
		int mostOfTheWorkflow = settings.integer(RunLimitSettings.MAX_WAITING_PER_WORKFLOW);
		if (runs.countWaitingOf(workflow.key(), mostOfTheWorkflow) >= mostOfTheWorkflow) {
			return new RunStartResult.QueueFull(RunLimitSettings.MAX_WAITING_PER_WORKFLOW, mostOfTheWorkflow);
		}
		return keepRun(workflow, sender, requestedAt, onlyOneRun, waitingOfTheTenant == 0)
			.<RunStartResult>map(RunStartResult.Started::new)
			.orElseGet(RunStartResult.Skipped::new);
	}

	/**
	 * Writes the entry of the tenant before the run record, so that a crash between the 2 writes leaves no run that nobody
	 * finds. A core instance can remove this entry before the run record is there, because no run waits then. So the second
	 * write of the entry comes after the run record.
	 *
	 * @param firstOfTheTenant {@code true} when no other run of the tenant waits, so its wait for a turn begins with this start
	 * @return nothing when another start of a workflow with only 1 run was faster; the next look of the queue then removes an
	 *         entry without a waiting run
	 */
	private Optional<RunView> keepRun(WorkflowRevision workflow, UserPrincipal sender, Instant requestedAt,
			boolean onlyOneRun, boolean firstOfTheTenant) {
		String username = users.usernamesOf(Set.of(sender.userId())).get(sender.userId());
		if (username == null) {
			throw new IllegalStateException("The sender of the start is no user of the current tenant.");
		}
		Duration maxWait = Duration.ofMinutes(settings.integer(RunLimitSettings.MAX_WAIT_MINUTES));
		TenantId tenant = currentTenant.get();
		if (firstOfTheTenant) {
			runQueues.keepFirstStart(tenant);
		}
		else {
			runQueues.keepStart(tenant);
		}
		Optional<RunView> waiting = runs.keepWaiting(workflow.key(), workflow.name(), sender.userId(),
				StartedBy.user(username), requestedAt, requestedAt.plus(maxWait), onlyOneRun);
		waiting.ifPresent(_ -> {
			runQueues.keepStart(tenant);
			signal.give();
		});
		return waiting;
	}

}
