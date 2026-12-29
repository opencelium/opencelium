package io.opencelium.core.dispatch.watch;

import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.context.SmartLifecycle;

import io.opencelium.core.dispatch.shared.RunLifecyclePhases;

final class RunWatchTimer implements SmartLifecycle {

	private static final Log log = LogFactory.getLog(RunWatchTimer.class);

	/** A read must show the change of a node in 2 seconds, and the write needs the largest part of this time. */
	private static final Duration INTERVAL = Duration.ofMillis(500);

	private final RunWatch watch;

	private final Supplier<ScheduledExecutorService> timers;

	private ScheduledExecutorService timer;

	private boolean failing;

	RunWatchTimer(RunWatch watch, Supplier<ScheduledExecutorService> timers) {
		this.watch = watch;
		this.timers = timers;
	}

	@Override
	public synchronized void start() {
		if (timer == null) {
			timer = timers.get();
			timer.scheduleWithFixedDelay(this::round, INTERVAL.toMillis(), INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
		}
	}

	@Override
	public synchronized void stop() {
		if (timer != null) {
			timer.shutdownNow();
			timer = null;
		}
	}

	@Override
	public synchronized boolean isRunning() {
		return timer != null;
	}

	@Override
	public int getPhase() {
		return RunLifecyclePhases.WATCH;
	}

	/** Catches each failure, because the timer starts no round after a round with an exception. */
	private void round() {
		try {
			watch.round();
			failing = false;
		}
		catch (RuntimeException | Error failure) {
			if (!failing) {
				failing = true;
				log.error("A round of the watch of the open runs failed with an exception of the class "
						+ failure.getClass().getName() + ". The next round tries it again.");
			}
		}
	}

}
