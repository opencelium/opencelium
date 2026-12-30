package io.opencelium.core.trigger.due;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.stream.Collectors;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.dispatch.RunStartsForTriggers;
import io.opencelium.core.dispatch.ScheduledStart;
import io.opencelium.core.dispatch.ScheduledStartResult;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.trigger.cron.CronRule;
import io.opencelium.core.trigger.schedule.DueSchedule;
import io.opencelium.core.trigger.schedule.DueScheduleService;
import io.opencelium.core.trigger.schedule.SkippedStart;
import io.opencelium.core.workflow.WorkflowsForTriggers;

class DueSchedules {

	private static final Log log = LogFactory.getLog(DueSchedules.class);

	/// Each start uses a connection of the database, and the requests need connections too.
	private static final int STARTS_AT_THE_SAME_TIME = 10;

	/// A next time older than this is missed: then only the last time up to now gets a run. A younger one gets its own
	/// run, also when a late look sees 2 times of a schedule for each second: the next look starts the second one.
	private static final Duration START_OF_A_DOWNTIME = Duration.ofSeconds(2);

	private final DueScheduleService schedules;

	private final WorkflowsForTriggers workflows;

	private final RunStartsForTriggers runs;

	private final TenantRunner tenantRunner;

	private final Clock clock;

	private final ThreadFactory threads;

	/// The keys of the schedules that failed in the last look of the tenant.
	private final Map<TenantId, Set<String>> failing = new ConcurrentHashMap<>();

	DueSchedules(DueScheduleService schedules, WorkflowsForTriggers workflows, RunStartsForTriggers runs,
			TenantRunner tenantRunner, Clock clock, ThreadFactory threads) {
		this.schedules = schedules;
		this.workflows = workflows;
		this.runs = runs;
		this.tenantRunner = tenantRunner;
		this.clock = clock;
		this.threads = threads;
	}

	/// Returns after the last start of the look, so that the caller can give a tenant only 1 look at a time.
	void look(TenantId tenant) {
		tenantRunner.run(tenant, () -> {
			Set<String> failed = startEach(tenant, schedules.findDue(clock.instant()));
			if (failed.isEmpty()) {
				failing.remove(tenant);
			}
			else {
				failing.put(tenant, failed);
			}
		});
	}

	private Set<String> startEach(TenantId tenant, List<DueSchedule> due) {
		if (due.isEmpty()) {
			return Set.of();
		}
		boolean paused = schedules.isPaused();
		Map<String, String> timeZones = workflows
			.findTimeZones(due.stream().map(DueSchedule::workflowKey).collect(Collectors.toSet()));
		Set<String> failedBefore = failing.getOrDefault(tenant, Set.of());
		Set<String> failed = ConcurrentHashMap.newKeySet();
		Semaphore free = new Semaphore(STARTS_AT_THE_SAME_TIME);
		try {
			for (DueSchedule schedule : due) {
				free.acquire();
				startAThread(free, () -> tenantRunner.run(tenant, () -> {
					if (!tryToStart(schedule, timeZones.get(schedule.workflowKey()), paused, failedBefore)) {
						failed.add(schedule.key());
					}
				}));
			}
		}
		catch (InterruptedException _) {
			// The end of core: the open starts come to their end, and no other one follows.
			Thread.currentThread().interrupt();
		}
		finally {
			free.acquireUninterruptibly(STARTS_AT_THE_SAME_TIME);
		}
		return failed;
	}

	private void startAThread(Semaphore free, Runnable task) {
		try {
			threads.newThread(() -> {
				try {
					task.run();
				}
				finally {
					free.release();
				}
			}).start();
		}
		catch (RuntimeException | Error noThread) {
			free.release();
			throw noThread;
		}
	}

	/// A schedule that fails stays due, so the next look tries it again.
	private boolean tryToStart(DueSchedule schedule, @Nullable String timeZone, boolean paused,
			Set<String> failedBefore) {
		try {
			start(schedule, timeZone, paused);
			return true;
		}
		catch (RuntimeException | Error failure) {
			if (!failedBefore.contains(schedule.key())) {
				// Only the class: the text of the exception can hold a value of the workflow.
				log.error("The start of the schedule " + schedule.key() + " failed with an exception of the class "
						+ failure.getClass().getName() + ". Core tries it again each second.");
			}
			return false;
		}
	}

	/// The start comes before the write of the next time: after a crash between them, the next look tries the start again,
	/// and the run records refuse a second run for the same time. In the other order, the crash would lose the run.
	private void start(DueSchedule schedule, @Nullable String timeZone, boolean paused) {
		if (timeZone == null) {
			schedules.delete(schedule.key());
			return;
		}
		CronRule rule = CronRule.ofASchedule(schedule.cron(), ZoneId.of(timeZone));
		if (paused) {
			// Else the time stays due, and the schedule starts a late run after the pause.
			schedules.keepNextTime(schedule, nextTimeAfter(clock.instant(), rule));
			return;
		}
		Instant dueAt = dueTimeOf(schedule, rule);
		switch (runs.start(new ScheduledStart(schedule.workflowKey(), schedule.key(), schedule.name(), dueAt))) {
			case ScheduledStartResult.WorkflowNotFound _ -> schedules.delete(schedule.key());
			case ScheduledStartResult.Started _, ScheduledStartResult.Repeated _ ->
				schedules.keepNextTime(schedule, nextTimeAfter(dueAt, rule));
			case ScheduledStartResult.Skipped _ ->
				countSkippedStart(schedule, nextTimeAfter(dueAt, rule), SkippedStart.Reason.RUN_SKIPPED);
			case ScheduledStartResult.QueueFull _ ->
				countSkippedStart(schedule, nextTimeAfter(dueAt, rule), SkippedStart.Reason.TOO_MANY_WAITING);
		}
	}

	private static @Nullable Instant nextTimeAfter(Instant moment, CronRule rule) {
		return rule.nextTimes(moment, 1).stream().findFirst().orElse(null);
	}

	private void countSkippedStart(DueSchedule schedule, @Nullable Instant nextRunAt, SkippedStart.Reason reason) {
		schedules.countSkippedStart(schedule, nextRunAt, new SkippedStart(clock.instant(), reason));
	}

	private Instant dueTimeOf(DueSchedule schedule, CronRule rule) {
		Instant now = clock.instant();
		boolean missed = schedule.nextRunAt().isBefore(now.minus(START_OF_A_DOWNTIME));
		return missed ? rule.lastTime(schedule.nextRunAt(), now) : schedule.nextRunAt();
	}

}
