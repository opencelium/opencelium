package io.opencelium.execution.engine.limits;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.execution.request.TooManyRequests;

/// 1 request, from the start of its wait to its end.
public final class CountedRequest {

	enum State {

		WAITING, WITH_A_TURN, OUT

	}

	private final ConnectorCount count;

	final @Nullable ConnectorLimits limits;

	/// Only the count reads and writes it and {@link #wentOutAt}, with its lock.
	State state = State.WAITING;

	long wentOutAt;

	private final Semaphore changes = new Semaphore(0);

	CountedRequest(ConnectorCount count, @Nullable ConnectorLimits limits) {
		this.count = count;
		this.limits = limits;
	}

	/// The first call gives the request its place in the sequence. Zero: it has its turn from now on. Another time: a
	/// new look before its end is useful only after a change of another request. Empty: only such a change can give it.
	public Optional<Duration> takeTheTurn() {
		return count.takeTheTurn(this);
	}

	/// Waits for a change of another request that can give the turn, but not longer than `longest`. A change since the
	/// last look ends the wait at once.
	public void awaitAChange(Duration longest) throws InterruptedException {
		if (changes.tryAcquire(TimeUnit.NANOSECONDS.convert(longest), TimeUnit.NANOSECONDS)) {
			changes.drainPermits();
		}
	}

	/// The request counts in the pace from the last call. Before that, its turn holds the place. `false` during a wait
	/// after a refusal: then the request does not go out, and it keeps its turn.
	public boolean wentOut() {
		return count.wentOut(this);
	}

	/// Only after a call of {@link #wentOut} that gave `true`. A `refusal` starts or lengthens the wait of the connector.
	public void ended(@Nullable TooManyRequests refusal) {
		count.ended(this, refusal);
	}

	/// For a request that did not go out. Without a turn, it leaves the sequence.
	public void giveBack() {
		count.giveBack(this);
	}

	void wake() {
		changes.release();
	}

}
