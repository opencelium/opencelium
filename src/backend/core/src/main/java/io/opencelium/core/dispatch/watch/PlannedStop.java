package io.opencelium.core.dispatch.watch;

import org.springframework.context.SmartLifecycle;

import io.opencelium.execution.engine.ProcessStopReason;
import io.opencelium.execution.engine.intake.RunIntake;

/**
 * Ends the open runs of this process at the end of the Spring context: the engine lets the open requests end, and then the
 * run records get their last states. A process without an open run ends at once.
 */
final class PlannedStop implements SmartLifecycle {

	/**
	 * After the web server, so that no new start comes. Before the end of the timer of the watch, so that a run gets its
	 * states and its signs of life also while the engine waits for its requests.
	 */
	private static final int PHASE = RunWatchTimer.PHASE + 1;

	private final RunIntake engine;

	private final LastStates lastStates;

	/** Spring stops this object only when it started, so not after a start of core that failed before it. */
	private volatile boolean running;

	/**
	 * @param engine     the engine of this process
	 * @param lastStates writes the ends that the engine reported
	 */
	PlannedStop(RunIntake engine, LastStates lastStates) {
		this.engine = engine;
		this.lastStates = lastStates;
	}

	@Override
	public void start() {
		running = true;
	}

	/** Holds the end of the Spring context until the runs ended. It holds no lock, because this can need some seconds. */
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
		return PHASE;
	}

}
