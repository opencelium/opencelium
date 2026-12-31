package io.opencelium.execution.testsupport.fake;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import io.opencelium.execution.authentication.RequestTurn;
import io.opencelium.execution.authentication.RunStop;

/// The turns of 1 node, without a count. The node gets each turn at once, unless the test lets it wait. After the stop of
/// the run, it gets none. The steps show each change of the turn, and what the test adds, for example a request at the
/// external system. A second look at a turn that the node already has is no step.
public final class FakeTurn implements RequestTurn {

	public static final String TAKE = "take";

	public static final String REQUEST_ENDED = "request-ended";

	public static final String GIVE_BACK = "give-back";

	private final RunStop stop;

	private final List<String> steps = new CopyOnWriteArrayList<>();

	private final Map<Integer, Runnable> waits = new HashMap<>();

	private final AtomicInteger looks = new AtomicInteger();

	private int number;

	private boolean taken;

	public FakeTurn(RunStop ofTheRun) {
		this.stop = ofTheRun;
	}

	/// The work occurs during the wait, on the thread of the node. The first turn has the number 1.
	public FakeTurn withAWait(int number, Runnable work) {
		waits.put(number, work);
		return this;
	}

	public void add(String step) {
		steps.add(step);
	}

	@Override
	public Taken take() {
		looks.incrementAndGet();
		Runnable wait = null;
		if (!taken) {
			number++;
			wait = waits.get(number);
			if (wait != null) {
				wait.run();
			}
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
		if (!taken) {
			throw new AssertionError("A request without a turn ended after these steps: " + steps);
		}
		taken = false;
		add(REQUEST_ENDED);
	}

	@Override
	public void giveBack() {
		if (taken) {
			taken = false;
			add(GIVE_BACK);
		}
	}

	public List<String> steps() {
		return List.copyOf(steps);
	}

	/// The number of the calls that asked for a turn, also when the node already had one.
	public int looks() {
		return looks.get();
	}

}
