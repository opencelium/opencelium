package io.opencelium.execution.testsupport.fake;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.authentication.RequestTurn;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.request.TooManyRequests;

/// The turns of 1 node, without a count. The node gets each turn at once, unless the test lets it wait. After the stop of
/// the run, it gets none. The steps show each change of the turn, and what the test adds, for example a request at the
/// external system. A second look at a turn that the node already has is no step.
public final class FakeTurn implements RequestTurn {

	public static final String TAKE = "take";

	public static final String REQUEST_ENDED = "request-ended";

	/// The end of a request that the external system refused.
	public static final String REFUSED = "refused";

	public static final String GIVE_BACK = "give-back";

	private final RunStop stop;

	private final List<String> steps = new CopyOnWriteArrayList<>();

	private final List<TooManyRequests> refusals = new CopyOnWriteArrayList<>();

	private final Map<Integer, Runnable> waits = new HashMap<>();

	private final Map<Integer, Runnable> waitsWithTheTurn = new HashMap<>();

	private final AtomicInteger looks = new AtomicInteger();

	private int number;

	private boolean taken;

	private boolean toldNotNow;

	public FakeTurn(RunStop ofTheRun) {
		this.stop = ofTheRun;
	}

	/// The work occurs during the wait, on the thread of the node. The first turn has the number 1.
	public FakeTurn withAWait(int number, Runnable work) {
		waits.put(number, work);
		return this;
	}

	/// The external system refuses a request of another node directly after the node got the turn with this number. The
	/// work occurs during the wait after the refusal, on the thread of the node.
	public FakeTurn withAWaitAfterTheTurn(int number, Runnable work) {
		waitsWithTheTurn.put(number, work);
		return this;
	}

	public void add(String step) {
		steps.add(step);
	}

	@Override
	public Taken take() {
		looks.incrementAndGet();
		if (taken && !toldNotNow && waitsWithTheTurn.containsKey(number)) {
			toldNotNow = true;
			return stop.isSet() ? Taken.RUN_ENDS : Taken.NOT_NOW;
		}
		Runnable wait = null;
		if (toldNotNow) {
			toldNotNow = false;
			wait = waitsWithTheTurn.remove(number);
		}
		else if (!taken) {
			number++;
			wait = waits.get(number);
		}
		if (wait != null) {
			wait.run();
		}
		if (stop.isSet()) {
			return Taken.RUN_ENDS;
		}
		if (!taken) {
			taken = true;
			add(TAKE);
		}
		return wait == null ? Taken.AT_ONCE : Taken.AFTER_A_WAIT;
	}

	@Override
	public void requestEnded() {
		requestEnded(null);
	}

	@Override
	public void requestEnded(@Nullable TooManyRequests refusal) {
		if (!taken) {
			throw new AssertionError("A request without a turn ended after these steps: " + steps);
		}
		taken = false;
		toldNotNow = false;
		if (refusal == null) {
			add(REQUEST_ENDED);
		}
		else {
			refusals.add(refusal);
			add(REFUSED);
		}
	}

	@Override
	public void giveBack() {
		if (taken) {
			taken = false;
			toldNotNow = false;
			add(GIVE_BACK);
		}
	}

	public List<String> steps() {
		return List.copyOf(steps);
	}

	public List<TooManyRequests> refusals() {
		return List.copyOf(refusals);
	}

	/// The number of the calls that asked for a turn, also when the node already had one.
	public int looks() {
		return looks.get();
	}

}
