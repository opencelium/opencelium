package io.opencelium.core.dispatch;

import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.context.SmartLifecycle;

/** Starts the rounds of the {@link RunWatch} at a fixed interval, from the start of the Spring context to its end. */
final class RunWatchTimer implements SmartLifecycle {

	private static final Log log = LogFactory.getLog(RunWatchTimer.class);

	/**
	 * A read shows the change of a node 2 seconds later or earlier. The interval is short enough that the write of the
	 * change has the largest part of this time.
	 */
	private static final Duration INTERVAL = Duration.ofMillis(500);

	/** Before the web server starts, and after it stopped: so the watch runs during each request. */
	private static final int PHASE = 0;

	private final RunWatch watch;

	private final Supplier<ScheduledExecutorService> timers;

	/** {@code null} while the timer does not run. */
	private ScheduledExecutorService timer;

	/** The last round failed. Only the thread of the timer uses this field. */
	private boolean failing;

	/**
	 * @param timers makes the thread of the rounds, a new one at each start, because a stop ends the thread for all time. The
	 *               stop of this object closes each of them.
	 */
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

	/** Starts no new round. The work of the last one ends by itself. */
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
		return PHASE;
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
