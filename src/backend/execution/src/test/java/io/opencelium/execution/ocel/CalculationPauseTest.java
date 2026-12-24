package io.opencelium.execution.ocel;

import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.ThrowingConsumer;

import io.opencelium.execution.testsupport.fake.FakeRunValues;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.LONG_COMPARISON;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.comparisonOf;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.longComparison;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.prepared;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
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

	private static final int LONG_CALCULATIONS = 40;

	private static final int NEW_CALCULATIONS = 20;

	/**
	 * Much more than a test that passes needs, also on a computer with much other work. It is less than the time after which
	 * the first of {@link #LONG_CALCULATIONS} on 1 carrier thread ends.
	 */
	private static final int BOUNDED_WAIT_SECONDS = 60;

	/**
	 * The test keeps each carrier thread but 1 busy, so the long calculation and the small ones share the last one. Many
	 * small calculations are necessary: when the long one only calls {@link Thread#yield()}, the first small ones get the
	 * carrier thread, but a later one waits for the end of the long one.
	 */
	@Test
	void valueLetsTheSmallCalculationsOfOtherRunsEndFirstWhenACalculationNeedsMuchTime() throws Exception {
		AtomicBoolean released = new AtomicBoolean();
		CountDownLatch started = new CountDownLatch(1);
		FakeRunValues small = new FakeRunValues().withValue("{#global.limit}", 50);
		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			try {
				keepAllCarriersButOneBusy(nodes, released);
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

	/**
	 * There are more long calculations than carrier threads. Java puts a new thread into a queue that depends on the thread
	 * that starts it, and with a pause that only parks the long ones, some queues get no carrier thread. So each small
	 * calculation has a starter of its own.
	 */
	@Test
	void valueLetsNewCalculationsStartWhenThereAreMoreLongCalculationsThanProcessors() throws Exception {
		FakeRunValues small = new FakeRunValues().withValue("{#global.limit}", 50);
		withLongCalculationsOnOneCarrier(nodes -> {
			CountDownLatch ended = new CountDownLatch(NEW_CALCULATIONS);
			for (int i = 0; i < NEW_CALCULATIONS; i++) {
				Thread.ofPlatform().start(() -> nodes.execute(() -> {
					value("{#global.limit} == '50'", small, HIGH_LIMITS);
					ended.countDown();
				}));
			}

			assertTrue(ended.await(BOUNDED_WAIT_SECONDS, TimeUnit.SECONDS),
					() -> ended.getCount() + " small calculations wait for the end of the long ones");
		});
	}

	/**
	 * The test controls the clock, so the speed of the computer has no effect. The calculation needs 1 ms for each look at
	 * the clock, which is much less than its limit together. The other run has the same carrier thread, so it works only in
	 * the pauses of the calculation, and it needs 50 ms each time.
	 */
	@Test
	void valueGivesItsResultWhenTheOtherRunsWorkLongerInItsPausesThanItsTimeLimit() throws Exception {
		AtomicLong now = new AtomicLong();
		AtomicLong timeOfTheOtherRun = new AtomicLong();
		AtomicBoolean released = new AtomicBoolean();
		Calculation calculation = new Calculation(() -> now.addAndGet(Duration.ofMillis(1).toNanos()));
		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			try {
				keepAllCarriersButOneBusy(nodes, released);
				nodes.execute(() -> {
					while (!released.get()) {
						now.addAndGet(Duration.ofMillis(50).toNanos());
						timeOfTheOtherRun.addAndGet(Duration.ofMillis(50).toNanos());
						// The same pause as in a calculation: with 1 of the 2 parts, the calculation can wait forever.
						LockSupport.parkNanos(1);
						Thread.yield();
					}
				});

				CalculationResult<Object> result = nodes
					.submit(() -> calculation.value(prepared(LONG_COMPARISON), comparisonOf(20),
							new CalculationLimits(500, 1)))
					.get(BOUNDED_WAIT_SECONDS, TimeUnit.SECONDS);

				assertCalculated("true", result);
				assertTrue(timeOfTheOtherRun.get() > Duration.ofSeconds(1).toNanos(),
						"the other run worked for less time than the limit");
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

	/** The calculation is so short that it can end before it looks at the interrupt during its work. */
	@Test
	void valueThrowsCancellationExceptionWhenTheNodeOfASmallCalculationIsCancelled() {
		FakeRunValues values = new FakeRunValues().withValue("{#global.limit}", 50);
		Thread.currentThread().interrupt();

		try {
			assertThrowsExactly(CancellationException.class,
					() -> value("{#global.limit} == '50'", values, HIGH_LIMITS));
		}
		finally {
			// The read of the flag also deletes it, so the thread of the tests has no interrupt after this test.
			assertTrue(Thread.interrupted(), "the interrupt flag of the thread");
		}
	}

	/** Runs the test while {@link #LONG_CALCULATIONS} long calculations share 1 carrier thread with it. */
	private static void withLongCalculationsOnOneCarrier(ThrowingConsumer<ExecutorService> test) throws Exception {
		AtomicBoolean released = new AtomicBoolean();
		CountDownLatch started = new CountDownLatch(LONG_CALCULATIONS);
		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			try {
				for (int i = 0; i < LONG_CALCULATIONS; i++) {
					nodes.execute(() -> longCalculation(started));
				}
				assertTrue(started.await(BOUNDED_WAIT_SECONDS, TimeUnit.SECONDS), "the long calculations started");
				keepAllCarriersButOneBusy(nodes, released);
				assertDoesNotThrow(() -> test.accept(nodes));
			}
			finally {
				// The close of the executor waits for each thread, also after a failed assertion.
				released.set(true);
				nodes.shutdownNow();
			}
		}
	}

	/** @param released ends the threads that keep the carrier threads busy */
	private static void keepAllCarriersButOneBusy(ExecutorService nodes, AtomicBoolean released)
			throws InterruptedException {
		int otherCarriers = Runtime.getRuntime().availableProcessors() - 1;
		CountDownLatch busyCarriers = new CountDownLatch(otherCarriers);
		for (int carrier = 0; carrier < otherCarriers; carrier++) {
			nodes.execute(() -> {
				busyCarriers.countDown();
				while (!released.get()) {
					Thread.onSpinWait();
				}
			});
		}
		assertTrue(busyCarriers.await(BOUNDED_WAIT_SECONDS, TimeUnit.SECONDS), "the other carriers are busy");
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
