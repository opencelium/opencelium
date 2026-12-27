package io.opencelium.core.dispatch.queue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

import org.springframework.stereotype.Service;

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

/**
 * Starts a workflow: it keeps the run record of a run that waits, and wakes the {@link RunQueue}. The run record is the place
 * of the run in the queue, so a restart of core or a lost wake loses no run. The service calculates the latest start time
 * 1 time, from the time of the request and from the setting {@value RunLimitSettings#MAX_WAIT_MINUTES}, so a later change of
 * the setting does not change it.
 * <p>
 * Before the write, the service compares the number of the waiting runs with the settings
 * {@value RunLimitSettings#MAX_WAITING} and {@value RunLimitSettings#MAX_WAITING_PER_WORKFLOW}. Each start reads them, so a
 * change applies without a restart. The comparison and the write are 2 steps without a lock: the limits only protect the run
 * queue from a very large number of runs, and a few more runs do no harm.
 */
@Service
final class StoredRunStartService implements RunStartService {

	private final WorkflowLookup workflows;

	private final UsernameLookup users;

	private final SettingReader settings;

	private final RunService runs;

	private final RunQueue queue;

	private final CurrentTenant currentTenant;

	private final Clock clock;

	StoredRunStartService(WorkflowLookup workflows, UsernameLookup users, SettingReader settings, RunService runs,
			RunQueue queue, CurrentTenant currentTenant, Clock clock) {
		this.workflows = workflows;
		this.users = users;
		this.settings = settings;
		this.runs = runs;
		this.queue = queue;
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
	 * Compares the runs of the tenant first. When the 2 limits are reached, the result thus names the limit that stops each
	 * workflow, and nobody tries another workflow in vain.
	 */
	private RunStartResult startOrRefuse(WorkflowRevision workflow, UserPrincipal sender, Instant requestedAt) {
		int mostOfTheTenant = settings.integer(RunLimitSettings.MAX_WAITING);
		if (runs.countWaiting(mostOfTheTenant) >= mostOfTheTenant) {
			return new RunStartResult.QueueFull(RunLimitSettings.MAX_WAITING, mostOfTheTenant);
		}
		int mostOfTheWorkflow = settings.integer(RunLimitSettings.MAX_WAITING_PER_WORKFLOW);
		if (runs.countWaitingOf(workflow.key(), mostOfTheWorkflow) >= mostOfTheWorkflow) {
			return new RunStartResult.QueueFull(RunLimitSettings.MAX_WAITING_PER_WORKFLOW, mostOfTheWorkflow);
		}
		return new RunStartResult.Started(keepRun(workflow, sender, requestedAt));
	}

	private RunView keepRun(WorkflowRevision workflow, UserPrincipal sender, Instant requestedAt) {
		String username = users.usernamesOf(Set.of(sender.userId())).get(sender.userId());
		if (username == null) {
			throw new IllegalStateException("The sender of the start is no user of the current tenant.");
		}
		Duration maxWait = Duration.ofMinutes(settings.integer(RunLimitSettings.MAX_WAIT_MINUTES));
		RunView waiting = runs.keepWaiting(workflow.key(), workflow.name(), sender.userId(), StartedBy.user(username),
				requestedAt, requestedAt.plus(maxWait));
		queue.lookForTheRunsOf(currentTenant.get());
		return waiting;
	}

}
