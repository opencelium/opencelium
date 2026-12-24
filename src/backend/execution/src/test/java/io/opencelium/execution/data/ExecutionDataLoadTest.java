package io.opencelium.execution.data;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.sun.management.ThreadMXBean;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueAnswer.AboveLimit;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.path.MemoryBudget;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertValue;
import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertNoMemoryUsed;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Many runs read their values at the same time, with the real memory of their evaluations:
 * <ul>
 * <li>The evaluations of small bodies end before the evaluation of a large body that started first.</li>
 * <li>The large body gives its value when all evaluations together have the memory that it needs. Else it gives the
 * memory limit, and the small bodies give their values.</li>
 * </ul>
 * 1 run reads many values of large bodies, with the real memory too:
 * <ul>
 * <li>1,000 paths on a body of 20 MB need less than 10 seconds, because they need 1 parse.</li>
 * <li>When a LOOP reads 2 such bodies and the budget has no space for both, each round still gets its values, and only the
 * time increases. The last reader frees all memory.</li>
 * </ul>
 * The test prints the time of each part, and the bytes in the budget after the last reader. This command shows the lines:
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

	/** The time of the hand test for the paths of 1 node on 1 body. With a parse for each path, they need much more. */
	private static final Duration LONGEST_TIME_OF_1000_PATHS = Duration.ofSeconds(10);

	/** Only 1 evaluation with {@link #LIMITS_OF_THE_LOOP} has space here, and no body beside it. */
	private static final int NO_SPACE_FOR_TWO_BODIES_MB = 200;

	/** In 1 GB, an evaluation with this limit has space beside 2 bodies. */
	private static final PathLimits LIMITS_OF_THE_LOOP = new PathLimits(20, 60, 300);

	/** 2 nodes, and then a LOOP with 1 node. */
	private static final List<OrderEntry> ORDER_WITH_TWO_BODIES = List.of(new Step("getCIs_1"), new Step("getPorts_1"),
			new Loop("loop_1", List.of(new Step("createCI_1"))));

	private static final String CI = "{#getCIs_1.rs.body.$.items[{#loop_1.index}].id}";

	private static final String PORT = "{#getPorts_1.rs.body.$.items[{#loop_1.index}].id}";

	private static final int ROUNDS = 10;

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

	@Test
	void nodeEndedNeedsLessThan10SecondsWhen1000PathsReadABodyOf20Mb() {
		applicationWithoutAStop(MEMORY_OF_ALL_EVALUATIONS_MB);
		String[] references = IntStream.range(0, 1_000)
			.mapToObj(place -> "{#large_1.rs.body.$.items[" + place + "].id}")
			.toArray(String[]::new);
		RunFixture run = run(references);
		ReceivedResponse body = bodyOf20Mb(0);
		long startOfTheEnd = System.nanoTime();

		assertTimeoutPreemptively(LONGEST_TIME_OF_1000_PATHS, () -> run.nodeEnds("large_1", body));

		System.out.println("1000 paths on a body of 20 MB: the node ended after " + millisecondsSince(startOfTheEnd)
				+ " ms");
		for (int place = 0; place < 1_000; place++) {
			assertValue(Integer.toString(place), run.ask(references[place]));
		}
	}

	/** The time is not asserted, because it depends on the computer: compare the lines of the 2 budgets. */
	@ParameterizedTest(name = "a budget of {0} MB")
	@ValueSource(ints = { MEMORY_OF_ALL_EVALUATIONS_MB, NO_SPACE_FOR_TWO_BODIES_MB })
	void answerGivesTheValuesAndTheLastReaderFreesTheMemoryWhenALoopReadsTwoBodiesOf20Mb(int budgetMb) {
		MemoryBudget budget = applicationWithoutAStop(budgetMb);
		RunFixture run = RunFixture
			.start(threads, LIMITS_OF_THE_LOOP, ORDER_WITH_TWO_BODIES, Map.of("createCI_1", List.of(CI, PORT)))
			.nodeEnds("getCIs_1", bodyOf20Mb(0))
			.nodeEnds("getPorts_1", bodyOf20Mb(5_000))
			.loopStarts("loop_1", List.of(), IntStream.range(0, ROUNDS).boxed().toList());
		long startOfTheRounds = System.nanoTime();

		for (int round = 0; round < ROUNDS; round++) {
			assertValue(Integer.toString(round), run.ask("createCI_1", List.of(round), CI));
			assertValue(Integer.toString(5_000 + round), run.ask("createCI_1", List.of(round), PORT));
			run.roundEnds("loop_1", List.of(round));
		}

		String line = "2 bodies of 20 MB in a budget of " + budgetMb + " MB: ";
		System.out.println(line + ROUNDS + " rounds ended after " + millisecondsSince(startOfTheRounds) + " ms with "
				+ budget.usedBytes() + " bytes in the budget");
		run.loopEnds("loop_1", List.of());
		assertNoMemoryUsed(budget);
		System.out.println(line + "the last reader ended with " + budget.usedBytes() + " bytes in the budget");
	}

	private void application(int memoryOfAllEvaluationsMb) {
		application(memoryOfAllEvaluationsMb, memory);
	}

	/** The evaluations have the real memory measure of the JVM, and no evaluation waits for the small ones. */
	private MemoryBudget applicationWithoutAStop(int memoryOfAllEvaluationsMb) {
		return application(memoryOfAllEvaluationsMb, LargeEvaluationMeasure.JVM::getCurrentThreadAllocatedBytes);
	}

	private MemoryBudget application(int memoryOfAllEvaluationsMb, LongSupplier measure) {
		MemoryBudget budget = new MemoryBudget((long) memoryOfAllEvaluationsMb * MB);
		threads = new EvaluationThreads(Executors.newFixedThreadPool(4), measure, System::nanoTime, budget);
		return budget;
	}

	/** @return 1,000 objects with 20,000 characters each; the first one has the {@code id} */
	private static ReceivedResponse bodyOf20Mb(int firstId) {
		return ResponseFixture.jsonOfNumberedItems(firstId, 1_000, 20_000);
	}

	private static long millisecondsSince(long nanoTime) {
		return Duration.ofNanos(System.nanoTime() - nanoTime).toMillis();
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

	private RunFixture run(String... references) {
		return RunFixture.start(threads, LIMITS, references);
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
