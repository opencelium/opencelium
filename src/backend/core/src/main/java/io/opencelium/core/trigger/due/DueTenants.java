package io.opencelium.core.trigger.due;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadFactory;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.trigger.schedule.DueScheduleService;

class DueTenants {

	private static final Log log = LogFactory.getLog(DueTenants.class);

	/// After more missed looks, the time of a schedule for each second is a missed time, and 1 look comes to the last one.
	private static final int MOST_FOLLOWING_LOOKS = 2;

	private final ScheduleTimesRepository entries;

	private final DueScheduleService schedules;

	private final DueSchedules dueSchedules;

	private final TenantRunner tenantRunner;

	private final Clock clock;

	private final ThreadFactory threads;

	/// Needs the lock of this object.
	private final Map<TenantId, Look> openLooks = new HashMap<>();

	/// The tenant of each entry whose last look failed.
	private final Set<String> failing = ConcurrentHashMap.newKeySet();

	/// A write needs the lock of this object.
	private volatile int stops;

	DueTenants(ScheduleTimesRepository entries, DueScheduleService schedules, DueSchedules dueSchedules,
			TenantRunner tenantRunner, Clock clock, ThreadFactory threads) {
		this.entries = entries;
		this.schedules = schedules;
		this.dueSchedules = dueSchedules;
		this.tenantRunner = tenantRunner;
		this.clock = clock;
		this.threads = threads;
	}

	/// Starts a look at each tenant with a due schedule, on a thread of its own, and does not wait for its end. A tenant
	/// with an open look gets the missed looks directly after it, at most 2: a look starts each schedule only 1 time, so
	/// without them, a schedule for each second stays late and loses times.
	void look() {
		int stopsBefore = stops;
		for (ScheduleTimesDocument entry : entries.findDue(clock.instant())) {
			try {
				start(new Look(TenantId.of(entry.tenantId()), entry, stopsBefore));
			}
			catch (RuntimeException | Error failure) {
				logTheFirst(entry.tenantId(), failure);
			}
		}
	}

	private synchronized void start(Look look) {
		if (look.isStopped()) {
			return;
		}
		Look open = openLooks.get(look.tenant);
		if (open != null) {
			open.missedLooks = Math.min(open.missedLooks + 1, MOST_FOLLOWING_LOOKS);
			return;
		}
		look.thread = threads.newThread(look);
		look.thread.start();
		// After the start, because a thread that does not start never ends its look. The end waits for this lock.
		openLooks.put(look.tenant, look);
	}

	/// The end is under the same lock as the read of the count. Else a missed look between the 2 is lost.
	private synchronized boolean goesOn(Look look) {
		if (look.missedLooks > 0 && !look.isStopped()) {
			look.missedLooks--;
			return true;
		}
		end(look);
		return false;
	}

	/// Changes nothing for a look that ended before, also when the tenant has a new open look by then.
	private synchronized void end(Look look) {
		openLooks.remove(look.tenant, look);
	}

	/// Interrupts each open look at a tenant, and waits up to the limit for the end of all of them together. A [#look]
	/// from before the stop that still reads the list starts no look after it. A later [#look] works again.
	void stop(Duration limit) {
		long end = System.nanoTime() + limit.toNanos();
		try {
			for (Thread look : interruptTheOpenLooks()) {
				look.join(Duration.ofNanos(end - System.nanoTime()));
			}
		}
		catch (InterruptedException _) {
			Thread.currentThread().interrupt();
		}
	}

	private synchronized List<Thread> interruptTheOpenLooks() {
		stops++;
		List<Thread> open = openLooks.values().stream().map(look -> look.thread).toList();
		open.forEach(Thread::interrupt);
		return open;
	}

	private void logTheFirst(String tenant, Throwable failure) {
		if (failing.add(tenant)) {
			// Only the class: the text of the exception can hold a value of the database.
			log.error("The look for the due schedules of a tenant failed with an exception of the class "
					+ failure.getClass().getName() + ". Core tries it again each second.");
		}
	}

	private final class Look implements Runnable {

		private final TenantId tenant;

		private final ScheduleTimesDocument firstEntry;

		private final int stopsBefore;

		/// Needs the lock of the outer object, the same as `missedLooks`.
		private @Nullable Thread thread;

		private int missedLooks;

		Look(TenantId tenant, ScheduleTimesDocument firstEntry, int stopsBefore) {
			this.tenant = tenant;
			this.firstEntry = firstEntry;
			this.stopsBefore = stopsBefore;
		}

		@Override
		public void run() {
			try {
				tenantRunner.run(tenant, this::lookAndCatchUp);
			}
			catch (RuntimeException | Error refused) {
				// The deployment mode can refuse the tenant.
				logUnlessStopped(refused);
			}
			finally {
				end(this);
			}
		}

		private void lookAndCatchUp() {
			tryTo(() -> lookAt(firstEntry));
			while (goesOn(this)) {
				tryTo(() -> findTheEntryAgain().ifPresent(this::lookAt));
			}
		}

		private Optional<ScheduleTimesDocument> findTheEntryAgain() {
			return entries.findDue(clock.instant())
				.stream()
				.filter(entry -> entry.tenantId().equals(tenant.value()))
				.findFirst();
		}

		/// The entry must be from before the read of the schedules, so that the write of the earliest time finds out about
		/// a write of a schedule in between.
		private void lookAt(ScheduleTimesDocument entry) {
			dueSchedules.look(tenant);
			// A schedule that stays due keeps the tenant due, so the next look tries it again.
			entries.keepTheEarliest(entry, schedules.findEarliestNextTime().orElse(null));
			failing.remove(tenant.value());
		}

		/// Logs a failure here, inside the task of the tenant, so that the log line names the tenant.
		private void tryTo(Runnable step) {
			try {
				step.run();
			}
			catch (RuntimeException | Error failure) {
				logUnlessStopped(failure);
			}
		}

		private void logUnlessStopped(Throwable failure) {
			// The stop interrupts an open look, and this is no error.
			if (!isStopped()) {
				logTheFirst(tenant.value(), failure);
			}
		}

		private boolean isStopped() {
			return stops != stopsBefore;
		}

	}

}
