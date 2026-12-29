package io.opencelium.core.dispatch.watch;

import org.springframework.context.SmartLifecycle;

import io.opencelium.core.dispatch.shared.RunLifecyclePhases;
import io.opencelium.execution.engine.ProcessStopReason;
import io.opencelium.execution.engine.intake.RunIntake;

final class PlannedStop implements SmartLifecycle {

	private final RunIntake engine;

	private final LastStates lastStates;

	private volatile boolean running;

	PlannedStop(RunIntake engine, LastStates lastStates) {
		this.engine = engine;
		this.lastStates = lastStates;
	}

	@Override
	public void start() {
		running = true;
	}

	@Override
	public void stop() {
		running = false;
		try {
			engine.stopOpenRuns(_ -> true, ProcessStopReason.PROCESS_ENDED);
		}
		finally {
			lastStates.write();
		}
	}

	@Override
	public boolean isRunning() {
		return running;
	}

	/** A Spring context that pauses goes on later in the same process, so its runs must not end. */
	@Override
	public boolean isPauseable() {
		return false;
	}

	@Override
	public int getPhase() {
		return RunLifecyclePhases.ENGINE;
	}

}
