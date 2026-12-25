package io.opencelium.execution.ocel;

import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntPredicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.ocel.CalculationResult.Calculated;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.CalculationNodes;
import io.opencelium.execution.testsupport.fixture.LargeCalculation;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.prepared;
import static io.opencelium.execution.testsupport.fixture.LargeCalculation.EXPRESSION;
import static io.opencelium.execution.testsupport.fixture.LargeCalculation.LARGE;
import static io.opencelium.execution.testsupport.fixture.LargeCalculation.SIGNAL;
import static io.opencelium.execution.testsupport.fixture.LargeCalculation.valueOfMb;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * All calculations of a process share a quarter of its memory. The process of these tests has 400 MB, so its calculations
 * have 100 MB:
 * <ul>
 * <li>A calculation that needs more than a small part waits until the memory of its full limit is free. A limit above the
 * memory of all calculations takes all memory that 1 calculation can have. The waiting calculations get their memory in
 * the order of their starts.</li>
 * <li>The wait does not count as time of the calculation, and then the calculation gives its result. It keeps nothing
 * during the wait, so it asks the run again after it.</li>
 * <li>A small calculation never waits for a large one.</li>
 * <li>The memory comes back at each end of a calculation. An interrupt ends the wait without a result.</li>
 * </ul>
 * No test depends on the exact size of the small parts. They have less than a quarter of the 100 MB together, and 1 of
 * them is less than 10 MB. The values need this memory only by the estimate of the calculation, and not in the test.
 */
@Timeout(60)
class CalculationMemoryTest {

	private static final long HEAP = 400L * MB;

	/** The number of the texts of {@link LargeCalculation#values} that need the memory of all calculations. */
	private static final int TEXTS_OF_ALL_CALCULATIONS = 1_000;

	/** The defaults of the settings. The memory limit is above the memory of all calculations. */
	private static final CalculationLimits LIMITS = new CalculationLimits(500, 5);

	/** 2 calculations with this limit have their memory at the same time, but not 3. */
	private static final CalculationLimits A_THIRD = new CalculationLimits(35, 5);

	/** A calculation with this limit has space beside no calculation with {@link #A_THIRD}. */
	private static final CalculationLimits TWO_THIRDS = new CalculationLimits(70, 5);

	/** It needs 20 MB. */
	private static final String LONG_TEXT = "a".repeat(10 * MB);

	/** Much more than there are small parts, so that each part that does not come back stops the next calculation. */
	private static final int SMALL_CALCULATIONS = 10_000;

	/** The clock of the calculations. Only a test moves it. It is not 0, because a real clock can have each value. */
	private final AtomicLong now = new AtomicLong(-1_000);

	private final Calculation calculation = new Calculation(now::get, HEAP);

	/** The calculations of {@link #startMany}. */
	private final CalculationNodes nodes = new CalculationNodes();

	/** Each calculation of {@link #startMany} keeps its memory here. */
	private final StopPoint end = new StopPoint();

	/** The texts of all calculations that came to {@link #end}. */
	private final AtomicInteger textsWithMemory = new AtomicInteger();

	@ParameterizedTest(name = "{0}")
	@MethodSource("operations")
	void operationWaitsAndGivesItsResultWhenAnotherCalculationHasTheMemory(String operation,
			Function<Calculation, CalculationResult<?>> work, Object expected) throws Exception {
		LargeCalculation first = large(70).untilItHasMemory();

		RunningCall<CalculationResult<?>> second = RunningCall.start(() -> work.apply(calculation));
		second.untilItWaits();
		first.letItEnd();

		assertEquals(expected, assertInstanceOf(Calculated.class, second.result()).value());
		assertCalculated("true", first.result());
	}

	static Stream<Arguments> operations() {
		FakeRunValues values = new FakeRunValues().withValue(LARGE, valueOfMb(20)).withValue("{#global.text}", LONG_TEXT);
		return Stream.of(
				operation("condition", calculation -> calculation.condition(prepared(LARGE + " exists"), values, LIMITS),
						true),
				operation("items", calculation -> calculation.items(prepared("[" + LARGE + " exists]"), values, LIMITS),
						List.of(true)),
				operation("value", calculation -> calculation.value(prepared(LARGE + " exists"), values, LIMITS), true),
				operation("text", calculation -> calculation.text(new ValueAnswer.Value(LONG_TEXT, false), LIMITS),
						LONG_TEXT),
				operation("text of an expression",
						calculation -> calculation.text(prepared("{#global.text}"), values, LIMITS), LONG_TEXT));
	}

	/**
	 * Many nodes can wait at the same time, and nothing counts a value that they hold during the wait. So the calculation
	 * loses the value before the wait, and it asks for the value again after it.
	 */
	@Test
	void textOfAnExpressionHoldsNoValueWhenItWaitsForMemory() throws Exception {
		LargeCalculation first = large(70).untilItHasMemory();
		AtomicInteger questions = new AtomicInteger();
		AtomicReference<WeakReference<Object>> lastValue = new AtomicReference<>();
		RunValues values = _ -> {
			Object value = valueOfMb(20);
			questions.incrementAndGet();
			lastValue.set(new WeakReference<>(value));
			return new ValueAnswer.Value(value, false);
		};

		RunningCall<CalculationResult<String>> second = RunningCall
			.start(() -> calculation.text(prepared(LARGE), values, LIMITS));
		second.untilItWaits();
		for (int i = 0; i < 20 && !lastValue.get().refersTo(null); i++) {
			System.gc();
		}
		boolean holdsNoValue = lastValue.get().refersTo(null);
		int questionsBeforeTheMemory = questions.get();
		first.letItEnd();

		assertInstanceOf(Calculated.class, second.result());
		assertAll(() -> assertTrue(holdsNoValue, "the calculation holds no value during the wait"),
				() -> assertEquals(1, questionsBeforeTheMemory, "the questions before the wait"),
				() -> assertEquals(2, questions.get(), "all questions"));
	}

	/**
	 * The value and its text get their memory together. With 2 calculations, 1 for the value and 1 for the text, the second
	 * one waits behind the third large calculation, and the value stays in memory during this wait.
	 */
	@Test
	void textOfAnExpressionWaitsOnlyOneTimeWhenItsValueAndItsTextNeedMuchMemory() throws Exception {
		FakeRunValues values = new FakeRunValues().withValue(LARGE, valueOfMb(20));
		LargeCalculation first = large(70).untilItHasMemory();
		RunningCall<CalculationResult<String>> second = RunningCall
			.start(() -> calculation.text(prepared(LARGE), values, LIMITS));
		second.untilItWaits();
		LargeCalculation third = large(70).untilItWaitsForMemory();

		first.letItEnd();
		third.untilItHasMemory();
		boolean endedBeforeTheThird = second.endsInTime();
		third.letItEnd();

		assertTrue(endedBeforeTheThird, "the text needs no second wait");
		assertInstanceOf(Calculated.class, second.result());
		assertCalculated("true", third.result());
	}

	/** The time limit is 5 seconds, and the clock moves by 1 hour while the second calculation waits. */
	@Test
	void valueGivesItsResultWhenItsWaitForMemoryIsLongerThanItsTimeLimit() throws Exception {
		LargeCalculation first = large(70).untilItHasMemory();
		LargeCalculation second = large(70).untilItWaitsForMemory();

		now.addAndGet(Duration.ofHours(1).toNanos());
		first.letItEnd();
		second.letItEnd();

		assertCalculated("true", first.result());
		assertCalculated("true", second.result());
	}

	@Test
	void valueWaitsOnlyWhenTheCalculationsBeforeItLeaveTooLittleMemory() throws Exception {
		LargeCalculation first = large(30, A_THIRD).untilItHasMemory();
		LargeCalculation second = large(30, A_THIRD).untilItHasMemory();
		LargeCalculation third = large(30, A_THIRD).untilItWaitsForMemory();

		first.letItEnd();
		third.untilItHasMemory();
		second.letItEnd();
		third.letItEnd();

		assertCalculated("true", first.result());
		assertCalculated("true", second.result());
		assertCalculated("true", third.result());
	}

	/** The free memory is sufficient for the third calculation from the start, but not for the second one. */
	@Test
	void valueGetsItsMemoryInTheOrderOfTheStartsWhenALaterCalculationNeedsLess() throws Exception {
		LargeCalculation first = large(30, A_THIRD).untilItHasMemory();
		LargeCalculation second = large(60, TWO_THIRDS).untilItWaitsForMemory();
		LargeCalculation third = large(30, A_THIRD).untilItWaitsForMemory();

		first.letItEnd();
		second.untilItHasMemory();
		third.untilItWaitsForMemory();
		second.letItEnd();
		third.untilItHasMemory().letItEnd();

		assertCalculated("true", second.result());
		assertCalculated("true", third.result());
	}

	/**
	 * The calculations of a row need 200 MB or 175 MB together, and all of them are there at the same time. Each one keeps
	 * its memory until the test ends the wait. The calculations with 0.1 MB can also have only a small part, and these
	 * parts count too.
	 */
	@ParameterizedTest(name = "{0} calculations with {1} texts of 0.1 MB")
	@CsvSource({ "2000, 1", "200, 10", "5, 350" })
	void valueWaitsWhenAllCalculationsTogetherNeedMoreThanAQuarterOfTheMemoryOfTheProcess(int calculations, int texts)
			throws Exception {
		startMany(calculations, texts);
		end.awaitTheThread();
		nodes.untilEachWaits();

		int textsAtTheSameTime = textsWithMemory.get();
		end.letItGoOn();

		assertInTheMemoryOfAllCalculations(textsAtTheSameTime);
		assertEachOfTheManyGivesItsResult();
	}

	/**
	 * Proves that the memory of the large calculations and all small parts together are not above the 100 MB. A process with
	 * 100 MB for the large ones and more memory for the small parts fails here. The test first finds the 2 sizes, in steps
	 * of 0.1 MB: the largest value that 1 calculation can have, and the largest value that ends in a small part. Then 1
	 * calculation has the first size, and as many other ones as possible have the second size at the same time.
	 */
	@Test
	void valueKeepsAllCalculationsInAQuarterOfTheProcessWhenTheLargestOneAndEachSmallPartHaveTheirMemory()
			throws Exception {
		int textsOfTheLargest = mostTexts(this::givesAValue);
		int textsOfASmallPart = mostTexts(this::givesAValueAtItsFirstStart);
		assertTrue(textsOfASmallPart > 0, "a small part has space for 1 text, or this test counts no small part");
		startMany(1, textsOfTheLargest);
		end.awaitTheThread();
		startMany(2_000, textsOfASmallPart);
		nodes.untilEachWaits();

		int textsAtTheSameTime = textsWithMemory.get();
		end.letItGoOn();

		assertInTheMemoryOfAllCalculations(textsAtTheSameTime);
		assertEachOfTheManyGivesItsResult();
	}

	/**
	 * There are many more large calculations than small parts. 1 of them has its memory, and all others wait. If each of
	 * them keeps its small part during the wait, no small part is free, and the small calculation waits for the large ones.
	 */
	@Test
	void valueGivesTheResultOfASmallCalculationWhenMoreLargeOnesWaitThanThereAreSmallParts() throws Exception {
		FakeRunValues values = new FakeRunValues().withValue("{#global.limit}", 50);
		PreparedExpression expression = prepared("{#global.limit} == 50");
		startMany(2_000, 200);
		end.awaitTheThread();
		nodes.untilEachWaits();
		int textsAtTheSameTime = textsWithMemory.get();

		RunningCall<CalculationResult<Object>> small = RunningCall
			.start(() -> calculation.value(expression, values, LIMITS));
		boolean endedBeforeTheLargeOnes = small.endsInTime();
		end.letItGoOn();

		assertInTheMemoryOfAllCalculations(textsAtTheSameTime);
		assertEachOfTheManyGivesItsResult();
		assertCalculated("true", small.result());
		assertTrue(endedBeforeTheLargeOnes, "the small calculation waited for the large ones");
	}

	/** Some of the small calculations end with an error or with an exception, and their small parts come back too. */
	@Test
	void valueGivesTheResultOfEachSmallCalculationWhenALargeOneHasTheMemoryAndAnotherOneWaits() throws Exception {
		PreparedExpression correct = prepared("{#global.limit} == 50");
		PreparedExpression incorrect = prepared("{#global.limit} && true");
		PreparedExpression withoutAnAnswer = prepared("{#global.unknown} exists");
		FakeRunValues values = new FakeRunValues().withValue("{#global.limit}", 50);
		LargeCalculation first = large(70).untilItHasMemory();
		LargeCalculation second = large(70).untilItWaitsForMemory();

		for (int i = 0; i < SMALL_CALCULATIONS; i++) {
			assertCalculated("true", calculation.value(correct, values, LIMITS));
			assertFailed(CalculationError.WRONG_TYPE, 16, calculation.value(incorrect, values, LIMITS));
			assertThrowsExactly(IllegalStateException.class, () -> calculation.value(withoutAnAnswer, values, LIMITS));
		}

		second.untilItWaitsForMemory();
		first.letItEnd();
		second.letItEnd();
		assertCalculated("true", first.result());
		assertCalculated("true", second.result());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("endsWithoutAValue")
	void valueGivesItsResultWhenTheCalculationWithTheMemoryEndsWithoutAValue(String end,
			Supplier<ValueAnswer> lastAnswer) throws Exception {
		LargeCalculation first = LargeCalculation.start(calculation, 70, LIMITS, lastAnswer).untilItHasMemory();
		LargeCalculation second = large(70).untilItWaitsForMemory();

		first.letItEnd();
		second.letItEnd();

		assertCalculated("true", second.result());
	}

	static Stream<Arguments> endsWithoutAValue() {
		return Stream.of(end("an error", () -> new ValueAnswer.AboveLimit(ExceededLimit.TIME)),
				end("an error of the engine", () -> {
					throw new IllegalStateException();
				}), end("a cancelled node", () -> {
					Thread.currentThread().interrupt();
					throw new CancellationException();
				}), end("an error of the JVM", () -> {
					throw new OutOfMemoryError();
				}));
	}

	/** The third calculation is behind the second one in the order, and it gets the memory after the first one. */
	@Test
	void valueThrowsCancellationExceptionAndKeepsTheInterruptFlagWhenItsNodeIsCancelledDuringTheWait()
			throws Exception {
		LargeCalculation first = large(70).untilItHasMemory();
		LargeCalculation second = large(70).untilItWaitsForMemory();
		LargeCalculation third = large(70).untilItWaitsForMemory();

		second.interrupt();

		Throwable failure = second.failure();
		assertAll(() -> assertEquals(CancellationException.class, failure.getClass()),
				() -> assertTrue(second.keptTheInterruptFlag(), "the interrupt flag of the thread"));
		third.untilItWaitsForMemory();
		first.letItEnd();
		third.letItEnd();
		assertCalculated("true", third.result());
	}

	/** The caller sees each question, for the report of the step. */
	@Test
	void valueAsksTheRunAgainOnlyWhenTheCalculationNeedsMoreThanASmallPart() throws Exception {
		FakeRunValues small = new FakeRunValues().withValue("{#global.limit}", 50);
		LargeCalculation large = large(70).letItEnd();

		assertCalculated("true", large.result());
		assertCalculated("true", calculation.value(prepared("{#global.limit} == 50"), small, LIMITS));

		assertEquals(List.of(LARGE, LARGE, SIGNAL), large.questions());
		assertEquals(List.of("{#global.limit}"), small.questions());
	}

	private LargeCalculation large(int valueMb) {
		return large(valueMb, LIMITS);
	}

	private LargeCalculation large(int valueMb, CalculationLimits limits) {
		return LargeCalculation.start(calculation, valueMb, limits);
	}

	/** Starts calculations with this number of texts each, which keep their memory until the test lets them end. */
	private void startMany(int calculations, int texts) {
		PreparedExpression expression = prepared(EXPRESSION);
		for (int i = 0; i < calculations; i++) {
			RunValues values = LargeCalculation.values(texts, () -> {
				textsWithMemory.addAndGet(texts);
				end.run();
			});
			nodes.start(() -> calculation.value(expression, values, LIMITS));
		}
	}

	private void assertEachOfTheManyGivesItsResult() throws Exception {
		for (CalculationResult<Object> result : nodes.results()) {
			assertCalculated("true", result);
		}
	}

	private static void assertInTheMemoryOfAllCalculations(int texts) {
		assertTrue(texts <= TEXTS_OF_ALL_CALCULATIONS,
				() -> "the calculations have " + texts + " texts of 0.1 MB at the same time");
	}

	/** @return the largest number of texts that agrees; each smaller number agrees too, and no larger one does */
	private static int mostTexts(IntPredicate agrees) {
		int most = 0;
		int tooMany = 2 * TEXTS_OF_ALL_CALCULATIONS;
		while (tooMany - most > 1) {
			int middle = (most + tooMany) / 2;
			if (agrees.test(middle)) {
				most = middle;
			}
			else {
				tooMany = middle;
			}
		}
		return most;
	}

	private boolean givesAValue(int texts) {
		return calculation.value(prepared(EXPRESSION), LargeCalculation.answers(texts), LIMITS) instanceof Calculated<?>;
	}

	/** The second start of a calculation asks for the large value again. */
	private boolean givesAValueAtItsFirstStart(int texts) {
		FakeRunValues answers = LargeCalculation.answers(texts);
		return calculation.value(prepared(EXPRESSION), answers, LIMITS) instanceof Calculated<?>
				&& answers.questions().equals(List.of(LARGE, SIGNAL));
	}

	private static Arguments operation(String name, Function<Calculation, CalculationResult<?>> work, Object expected) {
		return arguments(name, work, expected);
	}

	private static Arguments end(String description, Supplier<ValueAnswer> lastAnswer) {
		return arguments(description, lastAnswer);
	}

}
