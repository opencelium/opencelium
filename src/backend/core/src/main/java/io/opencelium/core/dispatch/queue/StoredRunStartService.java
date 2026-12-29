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
		// The access comes first: neither a skipped start nor a full run queue must show anything about a workflow to a
		// sender who cannot start it.
		return workflows.findForStart(sender, key)
			.map(workflow -> startOrRefuse(workflow, sender, requestedAt))
			.orElseGet(RunStartResult.NotFound::new);
	}

	/**
	 * The limits and the write are 2 steps without a lock: starts at the same time can put a few more runs into the run
	 * queue, which does no harm. The limit of the tenant comes first, because it stops each workflow, and nobody then
	 * tries another one in vain.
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
	 * The entry of the tenant comes before the run record, so that a crash between the 2 writes leaves no run that
	 * nobody finds. A core instance can remove this entry before the run record is there, so the second write of the
	 * entry comes after it.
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
