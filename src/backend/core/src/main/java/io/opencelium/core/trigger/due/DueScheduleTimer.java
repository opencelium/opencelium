package io.opencelium.core.trigger.due;

import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Supplier;

import org.springframework.context.SmartLifecycle;

final class DueScheduleTimer implements SmartLifecycle {

	private final DueSchedules dueSchedules;

	private final Supplier<ScheduledExecutorService> timers;

	DueScheduleTimer(DueSchedules dueSchedules, Supplier<ScheduledExecutorService> timers) {
		this.dueSchedules = dueSchedules;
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
