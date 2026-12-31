package io.opencelium.execution.engine.limits;

import java.time.Duration;
import java.util.Optional;

/// 1 request, from the start of its wait to its end.
public final class CountedRequest {

	CountedRequest() {
		throw new UnsupportedOperationException();
	}

	/// Zero: the request has its turn from now on. Another time: a new look before its end is useful only after a change of
	/// another request. Empty: only such a change can give the turn.
	public Optional<Duration> takeTheTurn() {
		throw new UnsupportedOperationException();
	}

	/// The request counts in the pace from the last call. Before that, its turn holds the place.
	public void wentOut() {
		throw new UnsupportedOperationException();
	}

	public void ended() {
		throw new UnsupportedOperationException();
	}

	/// For a request that did not go out. Without a turn, it leaves the sequence.
	public void giveBack() {
		throw new UnsupportedOperationException();
	}

}
