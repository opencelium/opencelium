package io.opencelium.execution.engine.flow;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.authentication.RequestTurn;
import io.opencelium.execution.engine.limits.CountedRequest;
import io.opencelium.execution.request.TooManyRequests;

/// The turn of 1 node at the limits of its connector. Only the thread of the node may use it.
final class NodeTurn implements RequestTurn {

	private static final Optional<Duration> ITS_TURN = Optional.of(Duration.ZERO);

	private final Supplier<Optional<CountedRequest>> nextRequest;

	private final NodePlace place;

	private final StopSign stop;

	/// The request with a turn; `null` without a turn.
	private @Nullable CountedRequest request;

	private boolean askedByTheNode;

	private boolean goesOut;

	/// The node got `NOT_NOW`, so its next call waits.
	private boolean mustWait;

	/// `nextRequest` gives a new request of the connector of the node, and nothing for a node without a connector.
	NodeTurn(Supplier<Optional<CountedRequest>> nextRequest, NodePlace place, StopSign stop) {
		this.nextRequest = nextRequest;
		this.place = place;
		this.stop = stop;
	}

	/// The turn comes before the place, so this wait is for a node without a place. `false` when the run ends.
	boolean takeBeforeTheStart() {
		return nextRequest.get()
			.map(waiting -> takeTheTurnOf(waiting, () -> stop.ofTheRequests()
				.resultBeforeTheStop(() -> awaitTheTurn(waiting))
				.orElse(false)) != Taken.RUN_ENDS)
			.orElse(true);
	}

	@Override
	public Taken take() {
		if (stop.isSet()) {
			return Taken.RUN_ENDS;
		}
		if (request != null) {
			if (mustWait) {
				return waitWithTheTurn(request);
			}
			// The first call of the node only gets the turn, also the one from before its start.
			if (askedByTheNode) {
				goesOut = request.wentOut();
				if (!goesOut) {
					mustWait = true;
					return Taken.NOT_NOW;
				}
			}
			askedByTheNode = true;
			return Taken.AT_ONCE;
		}
		askedByTheNode = true;
		// A node with a place and without a turn never waits, so that the places of the run become free.
		return nextRequest.get()
			.map(waiting -> takeTheTurnOf(waiting, () -> place.waitWithoutThePlace(() -> awaitTheTurn(waiting))))
			.orElse(Taken.AT_ONCE);
	}

	@Override
	public void requestEnded(@Nullable TooManyRequests refusal) {
		if (request != null) {
			request.ended(refusal);
			forget();
		}
	}

	@Override
	public void giveBack() {
		if (request != null) {
			request.giveBack();
			forget();
		}
	}

	/// For each end of the node. After the call directly before a request, the request possibly went out.
	void end() {
		if (goesOut) {
			requestEnded(null);
		}
		else {
			giveBack();
		}
	}

	/// The node keeps its turn during the wait after a refusal, but not its place in the run.
	private Taken waitWithTheTurn(CountedRequest withATurn) {
		mustWait = false;
		return place.waitWithoutThePlace(() -> awaitTheTurn(withATurn)) ? Taken.AFTER_A_WAIT : Taken.RUN_ENDS;
	}

	private Taken takeTheTurnOf(CountedRequest waiting, BooleanSupplier waitForIt) {
		Taken taken = Taken.RUN_ENDS;
		try {
			if (waiting.takeTheTurn().equals(ITS_TURN)) {
				taken = Taken.AT_ONCE;
			}
			else if (waitForIt.getAsBoolean()) {
				taken = Taken.AFTER_A_WAIT;
			}
		}
		finally {
			// A request that stays in the sequence stops each later one until the end of the process.
			if (taken == Taken.RUN_ENDS) {
				waiting.giveBack();
			}
			else {
				request = waiting;
			}
		}
		return taken;
	}

	/// `false` when the run ends. Only for a place where the stop of the run can interrupt the thread.
	private boolean awaitTheTurn(CountedRequest waiting) {
		try {
			while (!stop.isSet()) {
				Optional<Duration> untilItsTurn = waiting.takeTheTurn();
				if (untilItsTurn.equals(ITS_TURN)) {
					return true;
				}
				// Nothing wakes the thread at the end of the longest run time.
				Duration left = stop.timeLeft();
				waiting.awaitAChange(untilItsTurn.filter(time -> time.compareTo(left) < 0).orElse(left));
			}
			return false;
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new CancellationException("The thread was interrupted in the wait for a connector.");
		}
	}

	private void forget() {
		request = null;
		askedByTheNode = false;
		goesOut = false;
		mustWait = false;
	}

}
