package io.opencelium.execution.transport.amqp;

import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;
import org.springframework.context.SmartLifecycle;

/// Runs the rounds of a broker connection on its own thread, so no request and no start waits for a broker.
public final class AmqpConnectionTimer implements SmartLifecycle {

	private static final Log log = LogFactory.getLog(AmqpConnectionTimer.class);

	/// The pause after a round. In core, a change of a setting, also of another core instance, applies only at the next
	/// round, and a round can wait long for a host that does not answer.
	private static final Duration INTERVAL = Duration.ofSeconds(5);

	/// A try to connect that the end of the application cuts off does no harm, so it must not hold the end for long.
	private static final Duration LONGEST_WAIT_AT_THE_END = Duration.ofSeconds(2);

	private final Runnable round;

	private final Runnable close;

	private final Supplier<AmqpConnectionState> state;

	private final Supplier<ScheduledExecutorService> timers;

	private @Nullable ScheduledExecutorService timer;

	private AmqpConnectionState loggedState = AmqpConnectionState.NOT_SET;

	private boolean failing;

	public AmqpConnectionTimer(Runnable round, Runnable close, Supplier<AmqpConnectionState> state,
			Supplier<ScheduledExecutorService> timers) {
		this.round = round;
		this.close = close;
		this.state = state;
		this.timers = timers;
	}

	public static ScheduledExecutorService newThread() {
		return new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().name("broker-connection").daemon().factory());
	}

	@Override
	public synchronized void start() {
		if (timer == null) {
			timer = timers.get();
			timer.scheduleWithFixedDelay(this::runRound, 0, INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
		}
	}

	@Override
	public synchronized void stop() {
		if (timer != null) {
			// On the timer thread, so the close comes after an open round, and the end does not wait for it.
			timer.execute(close);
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
	private void runRound() {
		try {
			// First, else a connection that was lost and that comes back in this round leaves no line in the log.
			if (loggedState == AmqpConnectionState.CONNECTED) {
				logTheStateWhenItChanged();
			}
			round.run();
			logTheStateWhenItChanged();
			failing = false;
		}
		catch (RuntimeException | Error failure) {
			if (!failing) {
				failing = true;
				// Only the class: the text of the exception can hold a value of the database or of the login.
				log.error("A check of the broker connection failed with an exception of the class "
						+ failure.getClass().getName() + ". The next check tries it again.");
			}
		}
	}

	private void logTheStateWhenItChanged() {
		AmqpConnectionState current = state.get();
		if (current == loggedState) {
			return;
		}
		loggedState = current;
		String message = "The state of the broker connection is " + current.code() + ".";
		if (current == AmqpConnectionState.NOT_SET || current == AmqpConnectionState.CONNECTED) {
			log.info(message);
		}
		else {
			log.warn(message);
		}
	}

}
