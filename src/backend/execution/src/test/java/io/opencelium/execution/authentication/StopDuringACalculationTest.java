package io.opencelium.execution.authentication;

import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.execution.testsupport.fixture.RunningCall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The stop of a run ends a calculation with an interrupt of its thread. The same thread sends requests before and after the
 * calculation, and an interrupt would end an open request. So the interrupt comes only during the calculation, and the
 * thread has no interrupt flag after it.
 * <p>
 * A script is a part of the calculation that the stop must not interrupt. The interrupt then comes directly after the script.
 */
@Timeout(60)
class StopDuringACalculationTest {

	private static final int CALCULATIONS = 200_000;

	private final RunStop stop = new RunStop();

	/** The next test uses the same thread. */
	@AfterEach
	void clearTheInterruptFlag() {
		Thread.interrupted();
	}

	@Test
	void resultBeforeTheStopGivesNothingAndLeavesNoInterruptWhenTheStopEndsTheCalculation() {
		Optional<String> result = stop.resultBeforeTheStop(() -> {
			stop.set();
			assertTrue(Thread.currentThread().isInterrupted(), "the stop interrupts the calculation");
			throw new CancellationException("The calculation ended at the interrupt.");
		});

		assertEquals(Optional.empty(), result);
		assertFalse(Thread.currentThread().isInterrupted(), "the interrupt flag after the calculation");
	}

	@Test
	void resultBeforeTheStopGivesTheResultAndLeavesNoInterruptWhenTheCalculationEndsInSpiteOfTheStop() {
		Optional<String> result = stop.resultBeforeTheStop(() -> {
			stop.set();
			return "4711";
		});

		assertEquals(Optional.of("4711"), result);
		assertFalse(Thread.currentThread().isInterrupted(), "the interrupt flag after the calculation");
	}

	/** Another thread of the run looks at the stop after the end of the run time, and this look ends the calculation. */
	@Test
	void isSetInterruptsTheOpenCalculationWhenTheRunTimeIsOver() throws Exception {
		AtomicBoolean over = new AtomicBoolean();
		RunStop timed = new RunStop(over::get);
		CountDownLatch calculates = new CountDownLatch(1);
		RunningCall<Optional<String>> calculation = RunningCall.start(() -> timed.resultBeforeTheStop(() -> {
			calculates.countDown();
			while (!Thread.currentThread().isInterrupted()) {
				Thread.onSpinWait();
			}
			throw new CancellationException("The calculation ended at the interrupt.");
		}));
		calculates.await();
		assertFalse(timed.isSet(), "the stop before the end of the run time");

		over.set(true);

		assertTrue(timed.isSet(), "the stop after the end of the run time");
		assertEquals(Optional.empty(), calculation.result());
	}

	@Test
	void withoutInterruptKeepsTheInterruptAwayFromThePartWhenTheStopComesDuringIt() {
		Optional<String> result = stop.resultBeforeTheStop(() -> {
			String part = stop.withoutInterrupt(() -> {
				stop.set();
				assertFalse(Thread.currentThread().isInterrupted(), "the interrupt flag during the part");
				return "4711";
			});
			assertTrue(Thread.currentThread().isInterrupted(), "the stop interrupts the calculation after the part");
			return part;
		});

		assertEquals(Optional.of("4711"), result);
		assertFalse(Thread.currentThread().isInterrupted(), "the interrupt flag after the calculation");
	}

	/** The stop comes between the calculation of the inputs of a script and its wait for the script engine. */
	@Test
	void withoutInterruptTakesTheInterruptAwayDuringThePartWhenTheStopCameBeforeIt() {
		stop.resultBeforeTheStop(() -> {
			stop.set();
			stop.withoutInterrupt(() -> {
				assertFalse(Thread.currentThread().isInterrupted(), "the interrupt flag during the part");
				return "4711";
			});
			assertTrue(Thread.currentThread().isInterrupted(), "the stop interrupts the calculation after the part");
			return "4712";
		});

		assertFalse(Thread.currentThread().isInterrupted(), "the interrupt flag after the calculation");
	}

	@Test
	void setInterruptsTheCalculationWhenItsPartWithoutAnInterruptEnded() {
		stop.resultBeforeTheStop(() -> {
			stop.withoutInterrupt(() -> "4711");

			stop.set();

			assertTrue(Thread.currentThread().isInterrupted(), "the stop interrupts the calculation");
			return "4712";
		});
	}

	@Test
	void withoutInterruptLeavesNoInterruptWhenThePartIsOutsideACalculation() {
		stop.withoutInterrupt(() -> {
			stop.set();
			return "4711";
		});

		assertFalse(Thread.currentThread().isInterrupted(), "the interrupt flag after the part");
	}

	/** The thread can have an open request at this moment. */
	@Test
	void setInterruptsNoThreadWhenItsCalculationEnded() {
		stop.resultBeforeTheStop(() -> "4711");

		stop.set();

		assertFalse(Thread.currentThread().isInterrupted(), "the interrupt flag after the stop");
	}

	@Test
	void resultBeforeTheStopThrowsAndKeepsTheInterruptWhenSomethingElseEndsTheCalculation() {
		assertThrows(CancellationException.class, () -> stop.resultBeforeTheStop(() -> {
			Thread.currentThread().interrupt();
			throw new CancellationException("The calculation ended at the interrupt.");
		}));

		assertTrue(Thread.currentThread().isInterrupted(), "the interrupt flag after the calculation");
	}

	/** The stop comes from another thread, at a random moment between 2 of the many short calculations or during one. */
	@Test
	void resultBeforeTheStopLeavesNoInterruptWhenTheStopComesAtTheStartOrAtTheEndOfACalculation() throws Exception {
		AtomicInteger done = new AtomicInteger();
		RunningCall<Boolean> calculations = RunningCall.start(() -> {
			while (stop.resultBeforeTheStop(done::incrementAndGet).isPresent() && done.get() < CALCULATIONS) {
				assertFalse(Thread.currentThread().isInterrupted(), "the interrupt flag between 2 calculations");
			}
			return Thread.currentThread().isInterrupted();
		});
		while (done.get() == 0) {
			Thread.onSpinWait();
		}

		stop.set();

		assertFalse(calculations.result(), "the interrupt flag after the last calculation");
	}

}
