package io.opencelium.execution.heartbeat;

import java.time.Clock;

/// Core ignores a heartbeat whose number is not higher than the last one of the worker, also after a restart.
public final class HeartbeatNumber {

	private final WorkerStateFile state;

	private final Clock clock;

	public HeartbeatNumber(WorkerStateFile state, Clock clock) {
		this.state = state;
		this.clock = clock;
	}

	public long next() {
		long next = Math.max(clock.millis(), state.number() + 1);
		// Before the send, so that no later start gives this number again.
		state.keepNumber(next);
		return next;
	}

}
