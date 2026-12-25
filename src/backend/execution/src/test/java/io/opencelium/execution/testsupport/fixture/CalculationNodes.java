package io.opencelium.execution.testsupport.fixture;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import io.opencelium.execution.ocel.CalculationResult;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Many nodes that calculate at the same time, each on its own virtual thread, as the engine has them. */
public final class CalculationNodes {

	private static final long LONGEST_WAIT_SECONDS = 30;

	private final List<Thread> threads = new ArrayList<>();

	private final List<FutureTask<CalculationResult<Object>>> calculations = new ArrayList<>();

	/** Starts the calculation of the next node. */
	public void start(Callable<CalculationResult<Object>> calculation) {
		FutureTask<CalculationResult<Object>> node = new FutureTask<>(calculation);
		calculations.add(node);
		threads.add(Thread.ofVirtual().start(node));
	}

	/** Returns when each node waits, for its memory or for the test. */
	public void untilEachWaits() {
		long start = System.nanoTime();
		while (!threads.stream().allMatch(RunningCall::waits)) {
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS), "each node waits");
			Thread.onSpinWait();
		}
	}

	/** Waits for the end of each node, which must give a result, in the order of the starts. */
	public List<CalculationResult<Object>> results() throws Exception {
		List<CalculationResult<Object>> results = new ArrayList<>();
		for (FutureTask<CalculationResult<Object>> calculation : calculations) {
			results.add(calculation.get(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS));
		}
		return results;
	}

}
