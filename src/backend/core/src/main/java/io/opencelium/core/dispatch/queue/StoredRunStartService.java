package io.opencelium.core.dispatch.queue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.RunStartData;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.dispatch.RunStartResult;
import io.opencelium.core.dispatch.RunStartService;
import io.opencelium.core.dispatch.RunStartsForTriggers;
import io.opencelium.core.dispatch.RunStartsForWebhooks;
import io.opencelium.core.dispatch.ScheduledStart;
import io.opencelium.core.dispatch.ScheduledStartResult;
import io.opencelium.core.dispatch.WebhookStart;
import io.opencelium.core.dispatch.WebhookStartResult;
import io.opencelium.core.dispatch.shared.RunLimitSettings;
import io.opencelium.core.dispatch.startdata.WaitingStartData;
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
final class StoredRunStartService implements RunStartService, RunStartsForTriggers, RunStartsForWebhooks {

	private final WorkflowLookup workflows;

	private final WorkflowsForRuns workflowsWithoutAccess;

	private final UsernameLookup users;

	private final SettingReader settings;

	private final RunService runs;

	private final WaitingStartData waitingStartData;

	private final RunQueuesRepository runQueues;

	private final QueueSignal signal;

	private final CurrentTenant currentTenant;

	private final Clock clock;

	StoredRunStartService(WorkflowLookup workflows, WorkflowsForRuns workflowsWithoutAccess, UsernameLookup users,
			SettingReader settings, RunService runs, WaitingStartData waitingStartData, RunQueuesRepository runQueues,
			QueueSignal signal, CurrentTenant currentTenant, Clock clock) {
		this.workflows = workflows;
		this.workflowsWithoutAccess = workflowsWithoutAccess;
		this.users = users;
		this.settings = settings;
		this.runs = runs;
		this.waitingStartData = waitingStartData;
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
			.map(workflow -> startOrRefuse(workflow, sender.userId(), () -> StartedBy.user(usernameOf(sender)), null,
					requestedAt))
			.orElseGet(RunStartResult.NotFound::new);
	}

	@Override
	public ScheduledStartResult start(ScheduledStart start) {
		Instant requestedAt = clock.instant();
		return workflowsWithoutAccess.findRevision(start.workflowKey())
			.map(workflow -> startAtItsTime(workflow, start, requestedAt))
			.orElseGet(ScheduledStartResult.WorkflowNotFound::new);
	}

	private ScheduledStartResult startAtItsTime(WorkflowRevision workflow, ScheduledStart start, Instant requestedAt) {
		StartedBy schedule = StartedBy.schedule(start.schedule(), start.name(), start.dueAt());
		return switch (startOrRefuse(workflow, null, () -> schedule, null, requestedAt)) {
			case RunStartResult.Started _ -> new ScheduledStartResult.Started();
			case RunStartResult.NotFound _ -> new ScheduledStartResult.WorkflowNotFound();
			case RunStartResult.Skipped _ -> repeatedOr(new ScheduledStartResult.Skipped(), start);
			case RunStartResult.QueueFull _ -> repeatedOr(new ScheduledStartResult.QueueFull(), start);
		};
	}

	/**
	 * The run of the same time can be the reason of each refusal, from another core instance or from before a crash. The
	 * earlier start possibly stopped before its last write, so the queue must get to know this run again.
	 */
	private ScheduledStartResult repeatedOr(ScheduledStartResult refusal, ScheduledStart start) {
		if (!runs.hasRunOf(start.schedule(), start.dueAt())) {
			return refusal;
		}
		runQueues.keepStart(currentTenant.get());
		signal.give();
		return new ScheduledStartResult.Repeated();
	}

	@Override
	public WebhookStartResult start(WebhookStart start) {
		Instant requestedAt = clock.instant();
		return workflowsWithoutAccess.findRevision(start.workflowKey())
			.map(workflow -> startAtOnce(workflow, start, requestedAt))
			.orElseGet(WebhookStartResult.WorkflowNotFound::new);
	}

	private WebhookStartResult startAtOnce(WorkflowRevision workflow, WebhookStart start, Instant requestedAt) {
		StartedBy webhook = StartedBy.webhook(start.webhook(), start.name());
		return switch (startOrRefuse(workflow, null, () -> webhook, start.startData(), requestedAt)) {
			case RunStartResult.Started started -> new WebhookStartResult.Started(started.run().run());
			case RunStartResult.NotFound _ -> new WebhookStartResult.WorkflowNotFound();
			case RunStartResult.Skipped _ -> new WebhookStartResult.Skipped();
			case RunStartResult.QueueFull _ -> new WebhookStartResult.QueueFull();
		};
	}

	/**
	 * The limits and the write are 2 steps without a lock: starts at the same time can put a few more runs into the run
	 * queue, which does no harm. The limit of the tenant comes first, because it stops each workflow, and nobody then
	 * tries another one in vain.
	 */
	private RunStartResult startOrRefuse(WorkflowRevision workflow, @Nullable String senderId,
			Supplier<StartedBy> startedBy, @Nullable RunStartData startData, Instant requestedAt) {
		boolean onlyOneRun = workflowsWithoutAccess.permitsOnlyOneRun(workflow.key());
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
		return keepRun(workflow, senderId, startedBy.get(), startData, requestedAt, onlyOneRun, waitingOfTheTenant == 0)
			.<RunStartResult>map(RunStartResult.Started::new)
			.orElseGet(RunStartResult.Skipped::new);
	}

	/**
	 * The entry of the tenant comes before the run record, so that a crash between the 2 writes leaves no run that
	 * nobody finds. A core instance can remove this entry before the run record is there, so the second write of the
	 * entry comes after it.
	 */
	private Optional<RunView> keepRun(WorkflowRevision workflow, @Nullable String senderId, StartedBy startedBy,
			@Nullable RunStartData startData, Instant requestedAt, boolean onlyOneRun, boolean firstOfTheTenant) {
		Duration maxWait = Duration.ofMinutes(settings.integer(RunLimitSettings.MAX_WAIT_MINUTES));
		TenantId tenant = currentTenant.get();
		if (firstOfTheTenant) {
			runQueues.keepFirstStart(tenant);
		}
		else {
			runQueues.keepStart(tenant);
		}
		String run = runs.newRunId();
		Instant startBefore = requestedAt.plus(maxWait);
		Optional<RunView> waiting = keepWithStartData(run, startData, startBefore, () -> runs.keepWaiting(run,
				workflow.key(), workflow.name(), senderId, startedBy, requestedAt, startBefore, onlyOneRun));
		waiting.ifPresent(_ -> {
			runQueues.keepStart(tenant);
			signal.give();
		});
		return waiting;
	}

	/**
	 * The start data comes before the run record, because the run can get its turn as soon as the record is there. A
	 * crash between the 2 writes leaves start data without a run, which the database deletes at its end time.
	 */
	private Optional<RunView> keepWithStartData(String run, @Nullable RunStartData startData, Instant startBefore,
			Supplier<Optional<RunView>> runRecord) {
		if (startData == null) {
			return runRecord.get();
		}
		Optional<RunView> waiting = Optional.empty();
		try {
			waitingStartData.keep(run, startData, startBefore);
			waiting = runRecord.get();
			return waiting;
		}
		finally {
			if (waiting.isEmpty()) {
				waitingStartData.delete(run);
			}
		}
	}

	private String usernameOf(UserPrincipal sender) {
		String username = users.usernamesOf(Set.of(sender.userId())).get(sender.userId());
		if (username == null) {
			throw new IllegalStateException("The sender of the start is no user of the current tenant.");
		}
		return username;
	}

}
