package io.opencelium.execution.ocel;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.execution.ocel.CalculationResult.Calculated;
import io.opencelium.execution.ocel.CalculationResult.Failed;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.CalculationNodes;
import io.opencelium.execution.testsupport.fixture.LargeCalculation;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertMessageHas;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.prepared;
import static io.opencelium.execution.testsupport.fixture.LargeCalculation.LARGE;
import static io.opencelium.execution.testsupport.fixture.LargeCalculation.valueOfMb;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Many calculations of a process at the same time:
 * <ul>
 * <li>The small calculations end before the large ones that started first.</li>
 * <li>Calculations that each need the memory of all calculations give their results one after the other, also when they
 * wait longer than their time limit.</li>
 * <li>A calculation above the memory of all calculations gives an error, and the other ones give their results.</li>
 * </ul>
 * The test prints the order, the time and the result of the calculations. No assertion uses this time, because it depends
 * on the computer. This command shows the lines:
 * {@code ./gradlew :execution:test --tests "*CalculationLoadTest" --info}
 */
@Timeout(120)
class CalculationLoadTest {

	/** The calculations have a quarter of it together. */
	private static final int MEMORY_OF_THE_PROCESS_MB = 400;

	/** The memory limit is above the memory of all calculations. */
	private static final CalculationLimits LIMITS = new CalculationLimits(500, 5);

	/** It is in the memory of all calculations, but there is no space for 2 of them. */
	private static final int LARGE_VALUE_MB = 70;

	/** It is above the memory of all calculations and below the memory limit. */
	private static final int TOO_LARGE_VALUE_MB = 110;

	private static final int SMALL_CALCULATIONS = 100;

	private static final int LARGE_CALCULATIONS = 5;

	/** Longer than the time limit. */
	private static final Duration TIME_WITH_THE_MEMORY = Duration.ofSeconds(10);

	private final long start = System.nanoTime();

	/** The clock of the calculations, so that a slow computer ends no calculation at its time limit. */
	private final AtomicLong now = new AtomicLong();

	private final Calculation calculation = new Calculation(now::get, (long) MEMORY_OF_THE_PROCESS_MB * MB);

	private final CalculationNodes nodes = new CalculationNodes();

	/** The first large calculation has all memory until the small ones have ended, and the second one waits for it. */
	@Test
	void resultsOfSmallCalculationsComeFirstWhenLargeOnesStartedBefore() throws Exception {
		LargeCalculation first = LargeCalculation.start(calculation, LARGE_VALUE_MB, LIMITS).untilItHasMemory();
		print("large 1", "has the memory of all calculations");
		LargeCalculation second = LargeCalculation.start(calculation, LARGE_VALUE_MB, LIMITS).untilItWaitsForMemory();
		print("large 2", "waits for memory");

		startTheSmallCalculations();
		assertEachSmallCalculationGivesItsResult();
		boolean aLargeOneHasEnded = first.hasEnded() || second.hasEnded();
		first.letItEnd();
		second.letItEnd();
		CalculationResult<Object> resultOfTheFirst = first.result();
		print("large 1", ended(resultOfTheFirst));
		CalculationResult<Object> resultOfTheSecond = second.result();
		print("large 2", ended(resultOfTheSecond));

		assertFalse(aLargeOneHasEnded, "the small calculations ended before the large ones");
		assertCalculated("true", resultOfTheFirst);
		assertCalculated("true", resultOfTheSecond);
	}

	/** Each calculation has the memory for 10 seconds of the clock, so the last one waits for 40 seconds. */
	@Test
	void resultsComeOneAfterTheOtherWhenEachCalculationNeedsAllMemoryForLongerThanTheTimeLimit() throws Exception {
		PreparedExpression expression = prepared(LargeCalculation.EXPRESSION);
		AtomicInteger withMemory = new AtomicInteger();
		AtomicInteger mostAtTheSameTime = new AtomicInteger();
		StopPoint allOfThemStarted = new StopPoint();
		for (int i = 1; i <= LARGE_CALCULATIONS; i++) {
			String name = "large " + i;
			RunValues values = LargeCalculation.values(LARGE_VALUE_MB * 10, () -> {
				mostAtTheSameTime.accumulateAndGet(withMemory.incrementAndGet(), Math::max);
				allOfThemStarted.run();
				print(name, "has its memory at " + secondsOfTheClock());
				now.addAndGet(TIME_WITH_THE_MEMORY.toNanos());
				withMemory.decrementAndGet();
			});
			nodes.start(() -> {
				CalculationResult<Object> result = calculation.value(expression, values, LIMITS);
				print(name, ended(result) + " before " + secondsOfTheClock());
				return result;
			});
		}
		allOfThemStarted.awaitTheThread();
		nodes.untilEachWaits();

		allOfThemStarted.letItGoOn();

		List<CalculationResult<Object>> results = nodes.results();
		assertEquals(1, mostAtTheSameTime.get(), "the calculations with their memory at the same time");
		assertEquals(LARGE_CALCULATIONS, results.size());
		for (CalculationResult<Object> result : results) {
			assertCalculated("true", result);
		}
	}

	@Test
	void resultIsAnErrorThatNamesTheProcessOnlyForTheCalculationAboveTheMemoryOfAllCalculations() throws Exception {
		FakeRunValues tooLarge = new FakeRunValues().withValue(LARGE, valueOfMb(TOO_LARGE_VALUE_MB));
		startTheSmallCalculations();

		CalculationResult<Object> result = calculation.value(prepared(LARGE + " exists"), tooLarge, LIMITS);
		print("too large", ended(result));

		assertAll(this::assertEachSmallCalculationGivesItsResult,
				() -> assertFailed(CalculationError.ABOVE_LIMIT, 0, result),
				() -> assertMessageHas(result, "memory", "process"));
	}

	/** Each small calculation is in its own run. */
	private void startTheSmallCalculations() {
		PreparedExpression expression = prepared("{#global.number}");
		for (int i = 0; i < SMALL_CALCULATIONS; i++) {
			String name = "small " + i;
			FakeRunValues values = new FakeRunValues().withValue("{#global.number}", i);
			nodes.start(() -> {
				CalculationResult<Object> result = calculation.value(expression, values, LIMITS);
				print(name, ended(result));
				return result;
			});
		}
	}

	private void assertEachSmallCalculationGivesItsResult() throws Exception {
		List<CalculationResult<Object>> results = nodes.results();
		assertEquals(SMALL_CALCULATIONS, results.size());
		for (int i = 0; i < SMALL_CALCULATIONS; i++) {
			assertCalculated(Integer.toString(i), results.get(i));
		}
	}

	private void print(String name, String event) {
		System.out.println(name + ": " + event + ", " + Duration.ofNanos(System.nanoTime() - start).toMillis()
				+ " ms after the start");
	}

	private String secondsOfTheClock() {
		return Duration.ofNanos(now.get()).toSeconds() + " s of the clock of the test";
	}

	private static String ended(CalculationResult<?> result) {
		return "ended with " + switch (result) {
			case Calculated<?> calculated -> calculated.value();
			case Failed<?> failed -> failed.error() + ": " + failed.message();
		};
	}

}
