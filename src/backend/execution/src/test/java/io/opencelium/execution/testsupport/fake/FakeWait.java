package io.opencelium.execution.testsupport.fake;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import io.opencelium.execution.node.RunWait;

/// Keeps the length of each wait and moves the clock of the run, without a real wait. The run goes on after each wait,
/// unless the test gives another answer.
public final class FakeWait implements RunWait {

	private final List<Duration> lengths = new CopyOnWriteArrayList<>();

	private final MovedClock clock;

	private Runnable step = () -> {
	};

	private boolean theRunGoesOn = true;

	public FakeWait(MovedClock clock) {
		this.clock = clock;
	}

	/// The step occurs in each wait, on the thread of the node that waits.
	public void during(Runnable step) {
		this.step = step;
	}

	public void answers(boolean theRunGoesOn) {
		this.theRunGoesOn = theRunGoesOn;
	}

	@Override
	public boolean beforeTheNextTry(Duration length) {
		lengths.add(length);
		step.run();
		clock.moveTo(clock.instant().plus(length));
		return theRunGoesOn;
	}

	public List<Duration> lengths() {
		return List.copyOf(lengths);
	}

}
