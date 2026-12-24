package io.opencelium.execution.data;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.sun.management.ThreadMXBean;

import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueAnswer.AboveLimit;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.path.MemoryBudget;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertValue;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Many runs read their values at the same time, with the real memory of their evaluations:
 * <ul>
 * <li>The evaluations of small bodies end before the evaluation of a large body that started first.</li>
 * <li>The large body gives its value when all evaluations together have the memory that it needs. Else it gives the
 * memory limit, and the small bodies give their values.</li>
 * </ul>
 * The test prints the time from the start to the end of each evaluation. This command shows the lines:
 * {@code ./gradlew :execution:test --tests "ExecutionDataLoadTest" --info}
 */
class ExecutionDataLoadTest {

	/**
	 * The memory of all evaluations together in the first test: the half of an application with 2 GB. The large body needs
	 * 77 MB of it, and a small body less than 1 MB. For the hand test, set 32 here: the line of the large body then ends
	 * with {@code AboveLimit[limit=MEMORY]}, and each small body still prints its value. The first test fails, because it
	 * expects the value of the large body.
	 */
	private static final int MEMORY_OF_ALL_EVALUATIONS_MB = 1024;

	/** Less than half of the memory that the large body needs, and much more than the small bodies need. */
	private static final int TOO_LITTLE_FOR_THE_LARGE_BODY_MB = 32;

	/** The memory is the default of the setting. The time is sufficient for a slow computer. */
	private static final PathLimits LIMITS = new PathLimits(20, 60, 1000);

	private static final int SMALL_EVALUATIONS = 100;

	private static final long LONGEST_WAIT_SECONDS = 30;

	private static final String ID = "{#large_1.rs.body.$.id}";

	private static final String TITLE = "{#getCI_1.rs.body.$.title}";

	private final LargeEvaluationMeasure memory = new LargeEvaluationMeasure();

	/** 1 virtual thread for each node, as the engine has them. */
	private final ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor();

	private final long start = System.nanoTime();

	private EvaluationThreads threads;

	@AfterEach
	void stopTheThreads() {
		memory.smallEvaluationsEnded.countDown();
		if (threads != null) {
			threads.close();
		}
		nodes.shutdownNow();
	}

	/** The large evaluation is in the middle of its work until all small evaluations have ended. */
	@Test
	void answersOfSmallBodiesComeFirstWhenTheEvaluationOfALargeBodyStartedBefore() throws Exception {
		application(MEMORY_OF_ALL_EVALUATIONS_MB);
		Future<ValueAnswer> large = nodes.submit(this::askForTheLargeBody);
		memory.waitUntilTheLargeEvaluationIsInTheMiddle(large);

		assertEachSmallBodyGivesItsValue();
		boolean largeHasEnded = large.isDone();
		memory.smallEvaluationsEnded.countDown();

		assertValue("4711", large.get(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS));
		assertFalse(largeHasEnded, "the small evaluations ended before the large one");
	}

	@Test
	void answerNamesTheMemoryLimitOnlyForTheLargeBodyWhenItNeedsMoreThanTheMemoryOfAllEvaluations() throws Exception {
		application(TOO_LITTLE_FOR_THE_LARGE_BODY_MB);
		Future<ValueAnswer> large = nodes.submit(this::askForTheLargeBody);

		assertEachSmallBodyGivesItsValue();
		memory.smallEvaluationsEnded.countDown();

		assertEquals(new AboveLimit(ExceededLimit.MEMORY), large.get(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS));
	}

	private void application(int memoryOfAllEvaluationsMb) {
		threads = new EvaluationThreads(Executors.newFixedThreadPool(4), memory, System::nanoTime,
				new MemoryBudget((long) memoryOfAllEvaluationsMb * MB));
	}

	/** Each small body is in its own run, and all runs ask at the same time. */
	private void assertEachSmallBodyGivesItsValue() throws Exception {
		List<Future<ValueAnswer>> answers = new ArrayList<>();
		for (int i = 0; i < SMALL_EVALUATIONS; i++) {
			String title = "Router " + i;
			answers.add(nodes.submit(() -> {
				ValueAnswer answer = run(TITLE).nodeEnds("getCI_1", json("{\"title\": \"" + title + "\"}"))
					.ask(TITLE);
				print("small body, " + title, answer);
				return answer;
			}));
		}
		for (int i = 0; i < SMALL_EVALUATIONS; i++) {
			assertEquals(new Value("Router " + i, false), answers.get(i).get(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS));
		}
	}

	private ValueAnswer askForTheLargeBody() {
		ValueAnswer answer = run(ID).nodeEnds("large_1", ResponseFixture.jsonOf20Mb()).ask(ID);
		print("large body of 20 MB", answer);
		return answer;
	}

	private RunFixture run(String reference) {
		return RunFixture.start(threads, LIMITS, reference);
	}

	private void print(String evaluation, ValueAnswer answer) {
		System.out.println(evaluation + ": ended after " + Duration.ofNanos(System.nanoTime() - start).toMillis()
				+ " ms with " + (answer instanceof Value(Object value, _) ? value : answer));
	}

	/**
	 * The real memory measure of the JVM. It stops the large evaluation in the middle of its work until the small
	 * evaluations have ended. No small evaluation starts before that, so the first evaluation that allocates much memory
	 * is the large one. It allocates more than 64 MB only after its new start with the memory of its full limit.
	 */
	private static final class LargeEvaluationMeasure implements LongSupplier {

		private static final long MUCH_MEMORY = 64L * MB;

		private static final ThreadMXBean JVM = (ThreadMXBean) ManagementFactory.getThreadMXBean();

		private final ThreadLocal<Long> atTheFirstRead = ThreadLocal.withInitial(JVM::getCurrentThreadAllocatedBytes);

		private final CountDownLatch inTheMiddle = new CountDownLatch(1);

		private final CountDownLatch smallEvaluationsEnded = new CountDownLatch(1);

		@Override
		public long getAsLong() {
			long first = atTheFirstRead.get();
			long allocated = JVM.getCurrentThreadAllocatedBytes();
			if (inTheMiddle.getCount() > 0 && allocated - first > MUCH_MEMORY) {
				inTheMiddle.countDown();
				waitForTheSmallEvaluations();
			}
			return allocated;
		}

		/** Also returns when the large evaluation has an answer before that, for example above its memory limit. */
		void waitUntilTheLargeEvaluationIsInTheMiddle(Future<?> large) throws InterruptedException {
			long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS);
			while (!inTheMiddle.await(10, TimeUnit.MILLISECONDS) && !large.isDone()) {
				assertTrue(System.nanoTime() - end < 0, "the large evaluation started");
			}
		}

		private void waitForTheSmallEvaluations() {
			try {
				smallEvaluationsEnded.await();
			}
			catch (InterruptedException stopped) {
				Thread.currentThread().interrupt();
			}
		}

	}

}
