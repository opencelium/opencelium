package io.opencelium.execution.heartbeat;

import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.NestedExceptionUtils;

import io.opencelium.common.transport.Heartbeat;
import io.opencelium.common.transport.HeartbeatMessage;
import io.opencelium.execution.secrets.WorkerKeys;

/// Sends on its own thread, so that a slow send holds up no other work.
public final class HeartbeatSender implements SmartLifecycle {

	private static final Log log = LogFactory.getLog(HeartbeatSender.class);

	private static final Duration INTERVAL = Duration.ofSeconds(10);

	private static final Duration LONGEST_WAIT_AT_THE_END = Duration.ofSeconds(2);

	private final String name;

	private final String version;

	private final WorkerKeys keys;

	private final HeartbeatNumber number;

	private final KeptCoreKey coreKey;

	private final Consumer<byte[]> broker;

	private final Supplier<ScheduledExecutorService> timers;

	private @Nullable ScheduledExecutorService timer;

	private boolean failing;

	public HeartbeatSender(String name, String version, WorkerKeys keys, HeartbeatNumber number, KeptCoreKey coreKey,
			Consumer<byte[]> broker, Supplier<ScheduledExecutorService> timers) {
		this.name = name;
		this.version = version;
		this.keys = keys;
		this.number = number;
		this.coreKey = coreKey;
		this.broker = broker;
		this.timers = timers;
		// Core shows the worker as online only after a heartbeat with its ID, so that one does not wait.
		coreKey.whenKept(this::sendNow);
	}

	public static ScheduledExecutorService newThread() {
		return new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().name("heartbeat").daemon().factory());
	}

	@Override
	public synchronized void start() {
		if (timer == null) {
			log.info("The worker ID is " + keys.publicKeys().workerId() + ".");
			timer = timers.get();
			timer.scheduleWithFixedDelay(this::send, 0, INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
		}
	}

	@Override
	public synchronized void stop() {
		if (timer != null) {
			timer.shutdown();
			// An open send writes into the data directory, so it must end first. A send that hangs must not hold the end.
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

	/// On the timer thread, so 2 heartbeats are never made at the same time.
	private synchronized void sendNow() {
		if (timer != null) {
			timer.execute(this::send);
		}
	}

	/// Catches each failure, because the timer starts no send after a send with an exception.
	private void send() {
		try {
			var heartbeat = new Heartbeat(name, version, keys.publicKeys(), number.next(), coreKey.coreId());
			broker.accept(HeartbeatMessage.write(heartbeat, keys::sign));
			failing = false;
		}
		catch (RuntimeException | Error failure) {
			if (!failing) {
				failing = true;
				// Only classes: the text of an exception can hold a value of the login.
				Throwable last = NestedExceptionUtils.getMostSpecificCause(failure);
				log.warn("A heartbeat failed with an exception of the class " + failure.getClass().getName()
						+ (last == failure ? "" : " with the cause " + last.getClass().getName())
						+ ". The worker sends the next one after " + INTERVAL.toSeconds() + " seconds.");
			}
		}
	}

}
