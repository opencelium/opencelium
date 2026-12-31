package io.opencelium.execution.engine.limits;

import java.time.Duration;
import java.time.InstantSource;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.connector.ConnectorLimits.Pace;

/// The requests of 1 connector, from all runs of the process.
public final class ConnectorCount {

	private static final Optional<Duration> ITS_TURN = Optional.of(Duration.ZERO);

	/// No pace has a longer period, so no run needs an older time.
	private static final long LONGEST_PERIOD_NANOS = TimeUnit.SECONDS.toNanos(Pace.MAX_SECONDS);

	private final LongSupplier nanoTime;

	/// In the sequence in which they started to wait. Only the first one can get its turn.
	private final LinkedHashSet<CountedRequest> waiting = new LinkedHashSet<>();

	/// The times of the requests that went out. An open one is in them too.
	private final LastTimes times = new LastTimes(Pace.MAX_REQUESTS);

	private int turnsWithoutARequest;

	private int openRequests;

	private long lastChange;

	ConnectorCount(LongSupplier nanoTime) {
		this.nanoTime = nanoTime;
		this.lastChange = nanoTime.getAsLong();
	}

	ConnectorCount(LongSupplier nanoTime, InstantSource clock) {
		throw new UnsupportedOperationException();
	}

	/// Its place in the sequence of the requests that wait comes with its first `takeTheTurn()`, also when its run has
	/// no limits.
	public CountedRequest nextRequest(@Nullable ConnectorLimits ofTheRun) {
		return new CountedRequest(this, ofTheRun);
	}

	synchronized Optional<Duration> takeTheTurn(CountedRequest request) {
		if (request.state != CountedRequest.State.WAITING) {
			return ITS_TURN;
		}
		// Not at its creation: only from here on does each caller give the request back after a failure, also after a
		// full memory. A request that stays in the sequence stops the connector until the end of the process.
		waiting.add(request);
		Optional<Duration> untilItsTurn = waiting.getFirst() == request ? untilAFreePlace(request.limits)
				: Optional.empty();
		if (untilItsTurn.equals(ITS_TURN)) {
			waiting.removeFirst();
			request.state = CountedRequest.State.WITH_A_TURN;
			turnsWithoutARequest++;
			change();
		}
		return untilItsTurn;
	}

	synchronized void wentOut(CountedRequest request) {
		if (request.state == CountedRequest.State.OUT) {
			times.remove(request.wentOutAt);
		}
		else {
			turnsWithoutARequest--;
			openRequests++;
			request.state = CountedRequest.State.OUT;
		}
		request.wentOutAt = nanoTime.getAsLong();
		times.add(request.wentOutAt);
		change();
	}

	synchronized void ended() {
		openRequests--;
		change();
	}

	synchronized void giveBack(CountedRequest request) {
		switch (request.state) {
			case WAITING -> waiting.remove(request);
			case WITH_A_TURN -> turnsWithoutARequest--;
			case OUT -> {
				openRequests--;
				times.remove(request.wentOutAt);
			}
		}
		change();
	}

	synchronized void stay() {
		lastChange = nanoTime.getAsLong();
	}

	synchronized boolean isOld() {
		// A difference, because the time of the JVM can overflow.
		return waiting.isEmpty() && turnsWithoutARequest == 0 && openRequests == 0
				&& nanoTime.getAsLong() - lastChange >= LONGEST_PERIOD_NANOS;
	}

	/// Only the first request of the sequence can get a turn after a change, so only its thread wakes.
	private void change() {
		stay();
		if (!waiting.isEmpty()) {
			waiting.getFirst().wake();
		}
	}

	/// Zero: a place is free now. Empty: only a change of another request can free one.
	private Optional<Duration> untilAFreePlace(@Nullable ConnectorLimits limits) {
		if (limits == null) {
			return ITS_TURN;
		}
		Integer parallel = limits.maxParallelRequests();
		if (parallel != null && turnsWithoutARequest + openRequests >= parallel) {
			return Optional.empty();
		}
		return limits.pace() == null ? ITS_TURN : untilAFreePlace(limits.pace());
	}

	private Optional<Duration> untilAFreePlace(Pace pace) {
		// A turn without a request can go out at each moment, so it takes a place of each period.
		int placesForTheTimes = pace.requests() - turnsWithoutARequest;
		if (placesForTheTimes <= 0) {
			return Optional.empty();
		}
		OptionalLong oldest = times.fromTheNewest(placesForTheTimes);
		if (oldest.isEmpty()) {
			return ITS_TURN;
		}
		long left = TimeUnit.SECONDS.toNanos(pace.seconds()) - (nanoTime.getAsLong() - oldest.getAsLong());
		return Optional.of(Duration.ofNanos(Math.max(0, left)));
	}

}
