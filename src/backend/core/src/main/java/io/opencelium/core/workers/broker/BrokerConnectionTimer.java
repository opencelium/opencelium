package io.opencelium.core.workers.broker;

import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;
import org.springframework.context.SmartLifecycle;

/// Checks the broker connection on its own thread, so no request of the API waits for a broker.
final class BrokerConnectionTimer implements SmartLifecycle {

	private static final Log log = LogFactory.getLog(BrokerConnectionTimer.class);

	/// The pause after a check. A change of a setting, also of another core instance, applies only at the next check, and
	/// a check can wait long for a host that does not answer.
	private static final Duration INTERVAL = Duration.ofSeconds(5);

	/// A try to connect that the end of core cuts off does no harm, so it must not hold the end for long.
	private static final Duration LONGEST_WAIT_AT_THE_END = Duration.ofSeconds(2);

	private final BrokerConnectionService broker;

	private final Supplier<ScheduledExecutorService> timers;

	private @Nullable ScheduledExecutorService timer;

	private boolean failing;

	BrokerConnectionTimer(BrokerConnectionService broker, Supplier<ScheduledExecutorService> timers) {
		this.broker = broker;
		this.timers = timers;
	}

	@Override
	public synchronized void start() {
		if (timer == null) {
			timer = timers.get();
			timer.scheduleWithFixedDelay(this::round, 0, INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
		}
	}

	@Override
	public synchronized void stop() {
		if (timer != null) {
			// On the timer thread, so the close comes after an open round, and the end of core does not wait for it.
			timer.execute(broker::close);
			timer.shutdown();
			try {
				timer.awaitTermination(LONGEST_WAIT_AT_THE_END.toMillis(), TimeUnit.MILLISECONDS);
			}
			catch (InterruptedException _) {
				Thread.currentThread().interrupt();
			}
			timer = null;
		}
	}

	@Override
	public synchronized boolean isRunning() {
		return timer != null;
	}

	/// Catches each failure, because the timer starts no round after a round with an exception.
	private void round() {
		try {
			broker.check();
			failing = false;
		}
		catch (RuntimeException | Error failure) {
			if (!failing) {
				failing = true;
				// Only the class: the text of the exception can hold a value of the database.
				log.error("A check of the broker connection failed with an exception of the class "
						+ failure.getClass().getName() + ". The next check tries it again.");
			}
		}
	}

}
