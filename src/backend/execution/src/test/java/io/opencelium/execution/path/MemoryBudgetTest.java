package io.opencelium.execution.path;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.execution.path.MemoryBudget.Portion;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The budget gives memory to work at the same time:
 * <ul>
 * <li>All callers together never have more than the budget. A caller that needs more than the full budget gets nothing,
 * without a wait.</li>
 * <li>A caller waits until its memory is free, and the callers get the memory in the order of their calls. So a call for
 * less memory does not overtake an earlier call.</li>
 * <li>A wait ends without memory when its time ends, when the thread is interrupted, and when the budget closes. The
 * next caller in the order then gets its memory.</li>
 * <li>The memory goes back 1 time, also when its holder gives it back 2 times.</li>
 * <li>No caller gets the memory that is reserved, and the rest is the full budget for the callers.</li>
 * </ul>
 */
@Timeout(30)
class MemoryBudgetTest {

	private static final long NO_WAIT = 0;

	private static final long NO_LIMIT = Long.MAX_VALUE;

	private final MemoryBudget budget = new MemoryBudget(100);

	@Test
	void takeGivesTheMemoryWithoutAWaitWhenItIsFree() throws Exception {
		assertTrue(budget.take(60, NO_WAIT).isPresent());
		assertTrue(budget.take(40, NO_WAIT).isPresent());
	}

	@Test
	void takeGivesTheMemoryWhenItIsTheFullBudget() throws Exception {
		assertTrue(budget.take(100, NO_WAIT).isPresent());
	}

	@Test
	void takeGivesNothingWithoutAWaitWhenTheMemoryIsMoreThanTheFullBudget() throws Exception {
		assertEquals(Optional.empty(), budget.take(101, NO_LIMIT));
	}

	@Test
	void takeGivesNothingWhenTheWaitEndsBeforeTheMemoryIsFree() throws Exception {
		take(60);

		assertEquals(Optional.empty(), budget.take(41, NO_WAIT));
		assertEquals(Optional.empty(), budget.take(41, Duration.ofMillis(20).toNanos()));
		assertTrue(budget.take(40, NO_WAIT).isPresent(), "the calls that ended keep no memory");
	}

	@Test
	void takeGivesTheMemoryWhenAnotherCallerGivesItBackDuringTheWait() throws Exception {
		take(40);
		Portion other = take(60);
		Caller waiting = callerThatWaits(60);

		other.close();

		waiting.portion();
		assertEquals(Optional.empty(), budget.take(1, NO_WAIT));
	}

	/** The second caller needs less than the free memory, but the first caller waits longer. */
	@Test
	void takeGivesTheMemoryInTheOrderOfTheCallsWhenALaterCallNeedsLess() throws Exception {
		Portion large = take(70);
		Portion small = take(30);
		Caller first = callerThatWaits(80);
		Caller second = callerThatWaits(30);

		small.close();
		assertEquals(Optional.empty(), budget.take(1, NO_WAIT), "a later call does not overtake");
		assertFalse(second.hasEnded(), "the second caller does not overtake the first one");

		large.close();
		Portion portionOfTheFirst = first.portion();
		assertFalse(second.hasEnded(), "only 20 are free");

		portionOfTheFirst.close();
		second.portion();
	}

	@Test
	void takeGivesTheMemoryToTheNextCallerWhenTheWaitOfTheCallerBeforeItEnds() throws Exception {
		take(70);
		Portion small = take(30);
		Caller first = callerThatWaits(80);
		Caller second = callerThatWaits(30);
		small.close();

		first.thread().interrupt();

		second.portion();
	}

	@Test
	void takeThrowsInterruptedExceptionAndTakesNoMemoryWhenTheWaitingThreadIsInterrupted() throws Exception {
		Portion other = take(100);
		Caller waiting = callerThatWaits(100);

		waiting.thread().interrupt();

		assertInstanceOf(InterruptedException.class, waiting.failure());
		other.close();
		assertTrue(budget.take(100, NO_WAIT).isPresent());
	}

	@Test
	void closeOfAPortionGivesTheMemoryBackOnceWhenItIsCalledTwice() throws Exception {
		take(40);
		Portion portion = take(60);

		portion.close();
		portion.close();

		assertEquals(Optional.empty(), budget.take(61, NO_WAIT));
		assertTrue(budget.take(60, NO_WAIT).isPresent());
	}

	/** The second close comes when another caller has the same memory. */
	@Test
	void closeOfAPortionTakesNoMemoryFromTheNextHolderWhenItIsCalledAgain() throws Exception {
		Portion portion = take(100);
		portion.close();
		take(100);

		portion.close();

		assertEquals(Optional.empty(), budget.take(1, NO_WAIT));
	}

	@Test
	void closeEndsEachWaitWithACancellationExceptionWhenTheMemoryIsNotFree() throws Exception {
		Portion other = take(100);
		Caller first = callerThatWaits(100);
		Caller second = callerThatWaits(1);

		budget.close();

		assertAll(() -> assertEquals(CancellationException.class, first.failure().getClass()),
				() -> assertEquals(CancellationException.class, second.failure().getClass()),
				() -> assertDoesNotThrow(other::close, "the holder gives its memory back after the close"));
	}

	@Test
	void takeThrowsCancellationExceptionWhenTheBudgetIsClosed() {
		budget.close();

		assertThrows(CancellationException.class, () -> budget.take(1, NO_WAIT));
	}

	/** The call for 71 has no limit of its wait, so it ends only because it is above the rest. */
	@Test
	void takeGivesNoReservedMemoryWhenAPartOfTheBudgetIsReserved() throws Exception {
		budget.reserve(30);

		assertEquals(70, budget.maxBytes());
		assertEquals(Optional.empty(), budget.take(71, NO_LIMIT));
		assertTrue(budget.take(70, NO_WAIT).isPresent());
		assertEquals(Optional.empty(), budget.take(1, NO_WAIT));
	}

	/** Each caller counts what all callers have, while it has its own memory. */
	@Test
	void takeNeverGivesMoreThanTheBudgetWhenManyCallersTakeAndGiveBackMemory() throws Exception {
		AtomicLong taken = new AtomicLong();
		AtomicLong most = new AtomicLong();
		List<Future<?>> callers = new ArrayList<>();
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			for (int i = 0; i < 16; i++) {
				long bytes = 10 + 5L * i;
				callers.add(threads.submit(() -> {
					for (int round = 0; round < 500; round++) {
						try (Portion _ = budget.take(bytes, NO_LIMIT).orElseThrow()) {
							most.accumulateAndGet(taken.addAndGet(bytes), Math::max);
							Thread.yield();
							taken.addAndGet(-bytes);
						}
					}
					return null;
				}));
			}
			for (Future<?> caller : callers) {
				caller.get(20, TimeUnit.SECONDS);
			}
		}

		assertTrue(most.get() <= 100, "the callers had " + most.get() + " at the same time");
		assertTrue(budget.take(100, NO_WAIT).isPresent(), "all memory is free again");
	}

	private Portion take(long bytes) throws InterruptedException {
		return budget.take(bytes, NO_WAIT).orElseThrow();
	}

	/** Starts a caller, and returns when it waits for the memory. So the next caller is after it in the order. */
	private Caller callerThatWaits(long bytes) {
		FutureTask<Portion> call = new FutureTask<>(() -> budget.take(bytes, NO_LIMIT).orElseThrow());
		Thread thread = Thread.ofPlatform().daemon().start(call);
		while (thread.getState() != Thread.State.WAITING && thread.getState() != Thread.State.TIMED_WAITING) {
			assertFalse(call.isDone(), "the call for " + bytes + " ended without a wait");
			Thread.onSpinWait();
		}
		return new Caller(thread, call);
	}

	/** A thread that takes memory from the budget. */
	private record Caller(Thread thread, FutureTask<Portion> call) {

		boolean hasEnded() {
			return call.isDone();
		}

		/** Waits for the end of the call, which must give the memory. */
		Portion portion() throws Exception {
			return call.get(10, TimeUnit.SECONDS);
		}

		/** Waits for the end of the call, which must fail. */
		Throwable failure() {
			return assertThrows(ExecutionException.class, () -> call.get(10, TimeUnit.SECONDS)).getCause();
		}

	}

}
