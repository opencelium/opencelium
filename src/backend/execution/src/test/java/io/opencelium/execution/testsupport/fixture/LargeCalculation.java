package io.opencelium.execution.testsupport.fixture;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.CalculationResult;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.testsupport.fake.FakeRunValues;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A calculation of {@link #EXPRESSION} on its own thread, with a value that needs much memory. A test controls it:
 * <ol>
 * <li>The calculation reads {@link #LARGE}, which needs much more than the small part with which a calculation
 * starts.</li>
 * <li>So only a calculation with the memory of its full limit asks for {@link #SIGNAL}. It keeps this memory until the
 * test lets it end. The run is the one that waits there, so it is no time of the calculation.</li>
 * </ol>
 */
public final class LargeCalculation {

	/** The reference to the large value. */
	public static final String LARGE = "{#global.large}";

	/** The reference that the calculation reads when it has the memory for the large value. */
	public static final String SIGNAL = "{#global.signal}";

	/** Its value is {@code true}. */
	public static final String EXPRESSION = LARGE + " exists && " + SIGNAL + " exists";

	private static final int TEXTS_OF_1_MB = 10;

	/** It needs almost 0.1 MB: 2 bytes for each character, and some bytes for the text itself. */
	private static final String TEXT = "x".repeat(52_400);

	private static final long LONGEST_WAIT_SECONDS = 10;

	private final FakeRunValues answers;

	private final CountDownLatch started = new CountDownLatch(1);

	private final StopPoint hasMemory = new StopPoint();

	private final RunningCall<CalculationResult<Object>> call;

	/** The interrupt flag of the thread at the end of the calculation. */
	private volatile boolean interrupted;

	private LargeCalculation(Calculation calculation, int valueMb, CalculationLimits limits,
			Supplier<ValueAnswer> lastAnswer) {
		this.answers = answers(valueMb * TEXTS_OF_1_MB);
		PreparedExpression expression = CalculationFixture.prepared(EXPRESSION);
		RunValues values = atTheSignal(answers, () -> {
			hasMemory.run();
			return lastAnswer.get();
		});
		this.call = RunningCall.start(() -> {
			try {
				return calculation.value(expression, question -> {
					started.countDown();
					return values.answer(question);
				}, limits);
			}
			finally {
				interrupted = Thread.currentThread().isInterrupted();
			}
		});
	}

	/** @param valueMb the approximate memory of the large value, which is some bytes less */
	public static LargeCalculation start(Calculation calculation, int valueMb, CalculationLimits limits) {
		return start(calculation, valueMb, limits, () -> new ValueAnswer.Value(true, false));
	}

	/** @param lastAnswer gives the answer for {@link #SIGNAL} when the test lets the calculation end, or throws an exception */
	public static LargeCalculation start(Calculation calculation, int valueMb, CalculationLimits limits,
			Supplier<ValueAnswer> lastAnswer) {
		return new LargeCalculation(calculation, valueMb, limits, lastAnswer);
	}

	/**
	 * @param texts         the number of the texts in the large value; 10 of them need almost 1 MB
	 * @param withItsMemory the work of the run before its answer for {@link #SIGNAL}, on the thread of the calculation
	 * @return the values of {@link #EXPRESSION} for 1 calculation
	 */
	public static RunValues values(int texts, Runnable withItsMemory) {
		return atTheSignal(answers(texts), () -> {
			withItsMemory.run();
			return new ValueAnswer.Value(true, false);
		});
	}

	/**
	 * @param texts the number of the texts in the large value, as for {@link #values}
	 * @return the values of {@link #EXPRESSION} for 1 calculation, which record its questions
	 */
	public static FakeRunValues answers(int texts) {
		return new FakeRunValues().withValue(LARGE, valueOf(texts)).withValue(SIGNAL, true);
	}

	/** @return a list that needs almost this memory by the estimate of a calculation, and only some kB in the test */
	public static List<String> valueOfMb(int megabytes) {
		return valueOf(megabytes * TEXTS_OF_1_MB);
	}

	/** Returns when the calculation has the memory of its full limit. */
	public LargeCalculation untilItHasMemory() {
		hasMemory.awaitTheThread();
		return this;
	}

	/** Returns when the calculation waits for its memory. The assertion fails for a calculation that has it. */
	public LargeCalculation untilItWaitsForMemory() throws InterruptedException {
		assertTrue(started.await(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS), "the calculation started");
		call.untilItWaits();
		assertFalse(hasMemory.isReached(), "the calculation went on without a wait for memory");
		return this;
	}

	/** Lets the calculation end, now or as soon as it has its memory. */
	public LargeCalculation letItEnd() {
		hasMemory.letItGoOn();
		return this;
	}

	public void interrupt() {
		call.interrupt();
	}

	public boolean hasEnded() {
		return call.hasEnded();
	}

	/** Waits for the end of the calculation, which must give a value or an error. */
	public CalculationResult<Object> result() throws Exception {
		return call.result();
	}

	/** Waits for the end of the calculation, which must throw an exception. */
	public Throwable failure() {
		return call.failure();
	}

	/** @return the interrupt flag of the thread at the end of the calculation */
	public boolean keptTheInterruptFlag() {
		return interrupted;
	}

	/** @return the questions of the calculation in their order, after its end */
	public List<String> questions() {
		return answers.questions();
	}

	private static List<String> valueOf(int texts) {
		return Collections.nCopies(texts, TEXT);
	}

	private static RunValues atTheSignal(FakeRunValues answers, Supplier<ValueAnswer> lastAnswer) {
		return question -> {
			ValueAnswer answer = answers.answer(question);
			return answers.questions().getLast().equals(SIGNAL) ? lastAnswer.get() : answer;
		};
	}

}
