package io.opencelium.execution.engine.flow;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;
import io.opencelium.common.workflow.OrderEntry.If;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A long order stops no other run. Java runs the virtual threads on 1 carrier thread for each processor, and it takes no
 * carrier thread away from a thread that only calculates. An IF with a small condition and an empty branch waits for
 * nothing, so a flow with very many of them must give its carrier thread to the threads of other runs again and again.
 */
class FlowPauseTest {

	private static final long LONGEST_WAIT_SECONDS = 20;

	/**
	 * The test keeps each carrier thread but 1 busy, so the walk and the thread of the other run share the last one. The
	 * order has no end in the time of a test: the walk ends when a condition sees the work of the other run. Without a pause,
	 * the other run never works, and the walk ends only after its longest time.
	 */
	@Test
	void walkLetsAnotherRunWorkWhenItsOrderHasVeryManySmallIfs() throws Exception {
		AtomicBoolean released = new AtomicBoolean();
		AtomicBoolean otherRunWorked = new AtomicBoolean();
		AtomicBoolean seenDuringTheWalk = new AtomicBoolean();
		CountDownLatch walkStarted = new CountDownLatch(1);
		long latestEnd = System.nanoTime() + Duration.ofSeconds(LONGEST_WAIT_SECONDS / 2).toNanos();
		ConditionCalculation conditions = new ConditionCalculation() {

			@Override
			public boolean runsAScript(String alias) {
				return false;
			}

			@Override
			public ConditionOutcome calculate(If entry) {
				walkStarted.countDown();
				seenDuringTheWalk.set(otherRunWorked.get());
				return seenDuringTheWalk.get() || System.nanoTime() > latestEnd ? theEndOfTheWalk()
						: new ConditionOutcome.Calculated(true);
			}

		};
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			try {
				keepAllCarriersButOneBusy(threads, released);
				Future<FlowEnd> walk = threads.submit(() -> new Flow("r-81f2", alias -> new NodeOutcome.Done(200),
						conditions, new NoReports(), Thread.ofVirtual().factory(), new StopSign())
					.walk(Collections.nCopies(Integer.MAX_VALUE, new If("if_1", List.of(), List.of()))));
				assertTrue(walkStarted.await(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS), "the walk started");
				threads.execute(() -> otherRunWorked.set(true));

				walk.get(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS);
			}
			finally {
				// The close of the executor waits for each thread, also after a failed assertion.
				released.set(true);
			}
		}
		assertTrue(seenDuringTheWalk.get(), "the other run waited for the end of the walk");
	}

	/** An error stops the walk, so it is the way out of an order without an end. */
	private static ConditionOutcome theEndOfTheWalk() {
		return new ConditionOutcome.Failed(
				new ReportedError("if_1", "/draft/nodes/if_1/condition", "wrong-result", 0, "The end of the test."));
	}

	/** @param released ends the threads that keep the carrier threads busy */
	private static void keepAllCarriersButOneBusy(ExecutorService threads, AtomicBoolean released)
			throws InterruptedException {
		int otherCarriers = Runtime.getRuntime().availableProcessors() - 1;
		CountDownLatch busyCarriers = new CountDownLatch(otherCarriers);
		for (int carrier = 0; carrier < otherCarriers; carrier++) {
			threads.execute(() -> {
				busyCarriers.countDown();
				while (!released.get()) {
					Thread.onSpinWait();
				}
			});
		}
		assertTrue(busyCarriers.await(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS), "the other carriers are busy");
	}

	/** Keeps nothing, because the order has very many entries. */
	private static final class NoReports implements RunReports {

		@Override
		public void jobMessageRefused(String run) {
		}

		@Override
		public void runStarted(String run, List<String> nodes) {
		}

		@Override
		public void nodeStarted(String run, String alias) {
		}

		@Override
		public void nodeEnded(NodeEndReport end) {
		}

		@Override
		public void runEnded(RunEndReport end) {
		}

	}

}
