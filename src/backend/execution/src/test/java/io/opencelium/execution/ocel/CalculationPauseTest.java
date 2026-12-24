package io.opencelium.execution.ocel;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import io.opencelium.execution.testsupport.fake.FakeRunValues;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.LONG_COMPARISON;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.longComparison;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A long calculation stops no other run. A calculation is on the virtual thread of its node, and Java runs the virtual
 * threads on 1 carrier thread for each processor. It takes no carrier thread away from a calculation, so the calculation
 * itself must give it to the next thread again and again. When its node is cancelled, the calculation ends.
 */
class CalculationPauseTest {

	/** The memory limit is out of reach, and the time limit is longer than a test that passes. */
	private static final CalculationLimits HIGH_LIMITS = new CalculationLimits(Integer.MAX_VALUE, 30);

	private static final int SMALL_CALCULATIONS = 300;

	private static final int BOUNDED_WAIT_SECONDS = 10;

	/**
	 * The test keeps each carrier thread but 1 busy, so the long calculation and the small ones share the last one. Many
	 * small calculations are necessary: when the long one only calls {@link Thread#yield()}, the first small ones get the
	 * carrier thread, but a later one waits for the end of the long one.
	 */
	@Test
	void valueLetsTheSmallCalculationsOfOtherRunsEndFirstWhenACalculationNeedsMuchTime() throws Exception {
		int otherCarriers = Runtime.getRuntime().availableProcessors() - 1;
		CountDownLatch busyCarriers = new CountDownLatch(otherCarriers);
		AtomicBoolean released = new AtomicBoolean();
		CountDownLatch started = new CountDownLatch(1);
		FakeRunValues small = new FakeRunValues().withValue("{#global.limit}", 50);
		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			try {
				for (int carrier = 0; carrier < otherCarriers; carrier++) {
					nodes.execute(() -> {
						busyCarriers.countDown();
						while (!released.get()) {
							Thread.onSpinWait();
						}
					});
				}
				assertTrue(busyCarriers.await(BOUNDED_WAIT_SECONDS, TimeUnit.SECONDS), "the other carriers are busy");
				Future<CalculationResult<Object>> longOne = nodes.submit(() -> longCalculation(started));
				assertTrue(started.await(BOUNDED_WAIT_SECONDS, TimeUnit.SECONDS), "the long calculation started");

				for (int i = 0; i < SMALL_CALCULATIONS; i++) {
					assertCalculated("true",
							nodes.submit(() -> value("{#global.limit} == '50'", small, HIGH_LIMITS)).get());
					assertFalse(longOne.isDone(), "a small calculation waited for the end of the long one");
				}
			}
			finally {
				// The close of the executor waits for each thread, also after a failed assertion.
				released.set(true);
				nodes.shutdownNow();
			}
		}
	}

	@Test
	void valueThrowsCancellationExceptionAndKeepsTheInterruptFlagWhenItsNodeIsCancelled() throws Exception {
		CountDownLatch started = new CountDownLatch(1);
		AtomicBoolean interrupted = new AtomicBoolean();
		FutureTask<CalculationResult<Object>> node = new FutureTask<>(() -> {
			try {
				return longCalculation(started);
			}
			finally {
				interrupted.set(Thread.currentThread().isInterrupted());
			}
		});

		Thread thread = Thread.ofVirtual().start(node);
		assertTrue(started.await(BOUNDED_WAIT_SECONDS, TimeUnit.SECONDS), "the calculation started");
		thread.interrupt();

		Throwable failure = assertThrows(ExecutionException.class,
				() -> node.get(BOUNDED_WAIT_SECONDS, TimeUnit.SECONDS)).getCause();
		assertAll(() -> assertEquals(CancellationException.class, failure.getClass()),
				() -> assertTrue(interrupted.get(), "the interrupt flag of the thread"));
	}

	/** @param started gets the signal at the first question, and at the latest at the end of the calculation */
	private static CalculationResult<Object> longCalculation(CountDownLatch started) {
		FakeRunValues numbers = longComparison();
		try {
			return value(LONG_COMPARISON, question -> {
				started.countDown();
				return numbers.answer(question);
			}, HIGH_LIMITS);
		}
		finally {
			started.countDown();
		}
	}

}
