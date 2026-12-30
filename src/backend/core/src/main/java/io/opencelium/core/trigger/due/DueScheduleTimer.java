package io.opencelium.core.trigger.due;

import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;
import org.springframework.context.SmartLifecycle;

final class DueScheduleTimer implements SmartLifecycle {

	private static final Log log = LogFactory.getLog(DueScheduleTimer.class);

	/// Core must write the run record 2 seconds or less after the time of a schedule.
	private static final Duration INTERVAL = Duration.ofSeconds(1);

	/// A start that the end of core cuts off does no harm, so a database without an answer must not hold the end for long.
	private static final Duration LONGEST_WAIT_AT_THE_END = Duration.ofSeconds(2);

	private final DueTenants dueTenants;

	private final Supplier<ScheduledExecutorService> timers;

	private @Nullable ScheduledExecutorService timer;

	private volatile boolean running;

	private boolean failing;

	DueScheduleTimer(DueTenants dueTenants, Supplier<ScheduledExecutorService> timers) {
		this.dueTenants = dueTenants;
		this.timers = timers;
	}

	@Override
	public synchronized void start() {
		if (timer == null) {
			running = true;
			timer = timers.get();
			// A fixed delay adds the length of each look, and then a schedule for each second loses a time now and then.
			timer.scheduleAtFixedRate(this::look, 0, INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
		}
	}

	@Override
	public synchronized void stop() {
		if (timer != null) {
			running = false;
			long end = System.nanoTime() + LONGEST_WAIT_AT_THE_END.toNanos();
			timer.shutdownNow();
			awaitTheOpenLook(timer);
			// Last, because the timer can start looks at the tenants until its own end.
			dueTenants.stop(Duration.ofNanos(end - System.nanoTime()));
			timer = null;
		}
	}

	private static void awaitTheOpenLook(ScheduledExecutorService stopped) {
		try {
			stopped.awaitTermination(LONGEST_WAIT_AT_THE_END.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException _) {
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public boolean isRunning() {
		return running;
	}

	/// After the run queue at a start, and before it at a stop. So no start comes when the queue does not work any more.
	@Override
	public int getPhase() {
		return DEFAULT_PHASE;
	}

	/// Catches each failure, because the timer starts no look after a look with an exception.
	private void look() {
		try {
			dueTenants.look();
			failing = false;
		}
		catch (RuntimeException | Error failure) {
			// The stop interrupts an open look, and this is no error.
			if (running && !failing) {
				failing = true;
				// Only the class: the text of the exception can hold a value of the database.
				log.error("A look for the due schedules failed with an exception of the class "
						+ failure.getClass().getName() + ". The next look tries it again.");
			}
		}
	}

}
