package io.opencelium.execution.heartbeat;

import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.springframework.context.SmartLifecycle;

import io.opencelium.execution.secrets.WorkerKeys;

public final class HeartbeatSender implements SmartLifecycle {

	private final String name;

	private final String version;

	private final WorkerKeys keys;

	private final HeartbeatNumber number;

	private final Consumer<byte[]> broker;

	private final Supplier<ScheduledExecutorService> timers;

	public HeartbeatSender(String name, String version, WorkerKeys keys, HeartbeatNumber number,
			Consumer<byte[]> broker, Supplier<ScheduledExecutorService> timers) {
		this.name = name;
		this.version = version;
		this.keys = keys;
		this.number = number;
		this.broker = broker;
		this.timers = timers;
	}

	@Override
	public void start() {
		throw new UnsupportedOperationException();
	}

	@Override
	public void stop() {
		throw new UnsupportedOperationException();
	}

	@Override
	public boolean isRunning() {
		throw new UnsupportedOperationException();
	}

}
