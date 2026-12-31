package io.opencelium.execution.data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.ocel.ValueQuestion.ItemValue;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.MemoryBudget;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fake.ThreadMemory;
import io.opencelium.execution.testsupport.fixture.RequestFixture;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;
import io.opencelium.execution.testsupport.fixture.RunStartFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertSameDigits;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertValue;
import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertNoMemoryUsed;
import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertOnlyBodiesUseMemory;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static io.opencelium.execution.testsupport.fixture.RunFixture.DEFAULT_LIMITS;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_LOOPS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A run reads a large body 1 time for many paths, and the last reader frees the memory of the body:
 * <ul>
 * <li>When a node ends, all paths of later nodes on its body need 1 parse. After the end of the node, the run has no
 * memory of the budget. The same applies to the body of the start data at the start of the run.</li>
 * <li>For a path with the number of a round, the run keeps only the value at the definite part of the path before that
 * number. The definite part ends before the first step that can name more than 1 place. All rounds and all paths with the
 * same definite part need 1 parse of that value.</li>
 * <li>Such a path gives the same answer as in the full body: a filter can read another part of the body, and a path with
 * a wildcard gives a list, also with 0 values.</li>
 * <li>The memory of the value is free after the end of the last reader: the end of the node or of the LOOP that reads it,
 * the end of a round around that LOOP, or a LOOP that does not execute. A cancelled node leaves no memory in use.</li>
 * <li>The close of the run frees all memory, also before the last reader ends and during an evaluation.</li>
 * </ul>
 * The memory measure of a test gives the same bytes for each read. The parse of the body {@link #BODY} reads it
 * approximately 260 times and a path to 1 place less than 10 times, so the reads tell a parse from a walk. The tests with
 * a LOOP use the order {@link RunFixture#ORDER_WITH_LOOPS}.
 */
@Timeout(60)
class ExecutionDataEndTest {

	/** 1 MB of text: 1,000 objects with the {@code id} 0 to 999. */
	private static final ReceivedResponse BODY = ResponseFixture.jsonOfNumberedItems(0, 1_000, 1_000);

	/** With this memory for each read, a parse of {@link #BODY} needs 25 MB, and a path to 1 place less than 1 MB. */
	private static final long BYTES_OF_A_READ = 100_000;

	/** The parse of {@link #BODY}, or of its list, reads the measure more than 250 times. */
	private static final long BYTES_OF_THE_PARSE = 25_000_000;

	private static final String ID_IN_LOOP_1 = "{#getCIs_1.rs.body.$.items[{#loop_1.index}].id}";

	private static final String TEXT_IN_LOOP_1 = "{#getCIs_1.rs.body.$.items[{#loop_1.index}].text}";

	private static final String ID_IN_LOOP_3 = "{#getCIs_1.rs.body.$.items[{#loop_3.index}].id}";

	private static final String CIS = """
			{"id":4711,"title":"Router","none":null,"wanted":2,"ip":"10.0.1.2","names":["Router","Switch"],\
			"place":{"names":["A","B"]},"ports":[["eth0","eth1"],["ge0","ge1"]],"{#loop_1.index}":["a","b"],\
			"$ref":["c","d"],\
			"items":[{"id":1,"price":1.10},{"id":2,"price":12345678901234567890123}],\
			"cis":[{"id":1,"ips":["10.0.0.1","10.0.0.2"]},{"id":2,"ips":["10.0.1.1","10.0.1.2"]}]}""";

	private static final String CIS_LIST = "[{\"id\":1,\"ips\":[\"10.0.0.1\",\"10.0.0.2\"]},"
			+ "{\"id\":2,\"ips\":[\"10.0.1.1\",\"10.0.1.2\"]}]";

	private static final String PORTS = "[[\"eth0\",\"eth1\"],[\"ge0\",\"ge1\"]]";

	private final ThreadMemory memory = new ThreadMemory();

	/** Lets an evaluation go on that the test stopped. */
	private final CountDownLatch release = new CountDownLatch(1);

	/** The memory of all evaluations in an application with 2 GB. */
	private final MemoryBudget budget = new MemoryBudget(1024L * MB);

	private final EvaluationThreads threads = new EvaluationThreads(Executors.newFixedThreadPool(4), memory, () -> 0L,
			budget);

	@BeforeEach
	void giveEachReadItsMemory() {
		memory.allocateBeforeEachRead(BYTES_OF_A_READ);
	}

	@AfterEach
	void closeTheThreads() {
		release.countDown();
		threads.close();
	}

	@Test
	void nodeEndedParsesTheBodyOnceWhenManyPathsReadIt() {
		long readsForOnePath = readsAtTheEndOfTheNode(run(idAt(0)));
		String[] references = IntStream.range(0, 20).mapToObj(ExecutionDataEndTest::idAt).toArray(String[]::new);
		RunFixture run = run(references);

		long readsForAllPaths = readsAtTheEndOfTheNode(run);

		assertTrue(readsForAllPaths < 2 * readsForOnePath, "20 paths read the measure " + readsForAllPaths
				+ " times, and 1 path " + readsForOnePath + " times");
		for (int place = 0; place < 20; place++) {
			assertValue(Integer.toString(place), run.ask(references[place]));
		}
	}

	/**
	 * The number of the round needs the text of the full list, and the other 15 paths need 1 place each. The budget has
	 * space for the evaluation of the list beside the body. With a second parse for the list, all paths together need more
	 * reads than 1 path of each kind alone.
	 */
	@Test
	void nodeEndedParsesTheBodyOnceWhenAPathWithTheNumberOfARoundReadsItToo() {
		PathLimits limits = new PathLimits(20, 5, 200);
		long readsForOnePlace = readsAtTheEndOfTheNode(
				RunFixture.start(threads, limits, ORDER_WITH_LOOPS, Map.of("reader_1", List.of(idAt(0)))));
		long readsForTheList = readsAtTheEndOfTheNode(
				RunFixture.start(threads, limits, ORDER_WITH_LOOPS, Map.of("createCI_1", List.of(ID_IN_LOOP_1))));
		List<String> places = IntStream.range(0, 15).mapToObj(ExecutionDataEndTest::idAt).toList();
		RunFixture run = RunFixture.start(threads, limits, ORDER_WITH_LOOPS,
				Map.of("reader_1", places, "createCI_1", List.of(ID_IN_LOOP_1)));

		long readsForAllPaths = readsAtTheEndOfTheNode(run);

		assertTrue(readsForAllPaths < readsForOnePlace + readsForTheList, "all paths read the measure " + readsForAllPaths
				+ " times, 1 place " + readsForOnePlace + " times, and the list " + readsForTheList + " times");
		run.loopStarts("loop_1", List.of(), rounds(2));
		assertAll(() -> assertValue("14", run.ask(idAt(14))),
				() -> assertValue("1", run.ask("createCI_1", List.of(1), ID_IN_LOOP_1)));
	}

	@Test
	void runParsesTheBodyOfTheStartDataOnceWhenManyPathsReadIt() {
		long before = memory.reads();
		startWithBody(webhookIdAt(0));
		long readsForOnePath = memory.reads() - before;
		String[] references = IntStream.range(0, 20).mapToObj(ExecutionDataEndTest::webhookIdAt).toArray(String[]::new);

		before = memory.reads();
		RunFixture run = startWithBody(references);
		long readsForAllPaths = memory.reads() - before;

		assertTrue(readsForAllPaths < 2 * readsForOnePath, "20 paths read the measure " + readsForAllPaths
				+ " times, and 1 path " + readsForOnePath + " times");
		assertNoMemoryUsed(budget);
		for (int place = 0; place < 20; place++) {
			assertValue(Integer.toString(place), run.ask(references[place]));
		}
	}

	@Test
	void nodeEndedLeavesNoMemoryInUseWhenNoPathHasTheNumberOfARound() {
		RunFixture run = run(idAt(0), idAt(999), "{#getCIs_1.rs.body.$.items[*].id}", "{#getCIs_1.rs.body.$.unknown}");

		run.nodeEnds("getCIs_1", BODY);

		assertNoMemoryUsed(budget);
		assertValue("999", run.ask(idAt(999)));
	}

	/**
	 * The thread of the node is interrupted in the evaluation of a later path, which comes after the parse of the body.
	 * That evaluation waits until the cancelled node stops it.
	 */
	@Test
	void nodeEndedLeavesNoMemoryInUseWhenTheNodeIsCancelledAfterTheFirstPath() {
		long readsForOnePath = readsAtTheEndOfTheNode(run("{#getCIs_1.rs.body.$.items[0:1].id}"));
		RunFixture run = run(IntStream.range(1, 21)
			.mapToObj(end -> "{#getCIs_1.rs.body.$.items[0:" + end + "].id}")
			.toArray(String[]::new));
		Thread node = Thread.currentThread();
		memory.doAtRead(readsForOnePath + 12, () -> {
			node.interrupt();
			waitForAnInterrupt();
		});

		try {
			assertThrows(CancellationException.class, () -> run.nodeEnds("getCIs_1", BODY));
		}
		finally {
			// The next test uses this thread.
			Thread.interrupted();
		}

		assertNoMemoryUsed(budget);
		assertEquals(Set.of(), run.data().keptValues());
	}

	@Test
	void answerParsesTheKeptValueOnceWhenEachRoundReadsItsPlace() {
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(ID_IN_LOOP_1))).nodeEnds("getCIs_1", BODY)
			.loopStarts("loop_1", List.of(), rounds(10));
		long before = memory.reads();
		assertValue("0", run.ask("createCI_1", List.of(0), ID_IN_LOOP_1));
		long readsOfTheFirstRound = memory.reads() - before;

		for (int round = 1; round < 10; round++) {
			assertValue(Integer.toString(round), run.ask("createCI_1", List.of(round), ID_IN_LOOP_1));
		}

		long readsOfTheNextRounds = memory.reads() - before - readsOfTheFirstRound;
		assertTrue(readsOfTheNextRounds < readsOfTheFirstRound, "9 rounds read the measure " + readsOfTheNextRounds
				+ " times, and the first round " + readsOfTheFirstRound + " times");
	}

	/** The 2 paths have the same definite part {@code $.items}. */
	@Test
	void answerParsesTheKeptValueOnceWhenTwoPathsOfARoundHaveTheSameDefinitePart() {
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(ID_IN_LOOP_1), "closeCI_1", List.of(TEXT_IN_LOOP_1)))
			.nodeEnds("getCIs_1", BODY)
			.loopStarts("loop_1", List.of(), rounds(2));
		long before = memory.reads();
		assertValue("1", run.ask("createCI_1", List.of(1), ID_IN_LOOP_1));
		long readsOfTheFirstPath = memory.reads() - before;

		assertValue("\"" + "x".repeat(1_000) + "\"", run.ask("closeCI_1", List.of(1), TEXT_IN_LOOP_1));

		long readsOfTheSecondPath = memory.reads() - before - readsOfTheFirstPath;
		assertTrue(readsOfTheSecondPath < readsOfTheFirstPath / 2, "the second path read the measure "
				+ readsOfTheSecondPath + " times, and the first one " + readsOfTheFirstPath + " times");
	}

	@Test
	void loopEndedFreesTheMemoryOfTheBodyWhenOnlyTheLoopReadsIt() {
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(ID_IN_LOOP_1))).nodeEnds("getCIs_1", BODY)
			.loopStarts("loop_1", List.of(), rounds(2));
		run.ask("createCI_1", List.of(0), ID_IN_LOOP_1);
		run.roundEnds("loop_1", List.of(0));
		assertTheBodyIsInTheBudget();

		run.roundEnds("loop_1", List.of(1)).loopEnds("loop_1", List.of());

		assertNoMemoryUsed(budget);
	}

	/** The nodes of the 2 LOOPs read the same value, so the end of the first LOOP is not the end of the last reader. */
	@Test
	void loopEndedKeepsTheMemoryOfTheBodyWhenALaterLoopReadsTheSameValue() {
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(ID_IN_LOOP_1), "report_1", List.of(ID_IN_LOOP_3)))
			.nodeEnds("getCIs_1", BODY)
			.loopStarts("loop_1", List.of(), rounds(1));
		long before = memory.reads();
		run.ask("createCI_1", List.of(0), ID_IN_LOOP_1);
		long readsWithAParse = memory.reads() - before;

		run.roundEnds("loop_1", List.of(0)).loopEnds("loop_1", List.of()).loopStarts("loop_3", List.of(), rounds(2));

		assertTheBodyIsInTheBudget();
		before = memory.reads();
		assertValue("1", run.ask("report_1", List.of(1), ID_IN_LOOP_3));
		assertTrue(memory.reads() - before < readsWithAParse / 2, "the later LOOP needs no new parse");

		run.roundEnds("loop_3", List.of(0)).roundEnds("loop_3", List.of(1)).loopEnds("loop_3", List.of());

		assertNoMemoryUsed(budget);
	}

	/** No node in the later LOOP has a round, so the end of the reads of the LOOP is the last one. */
	@Test
	void readsEndedFreesTheMemoryOfTheBodyWhenALaterLoopThatReadsItDoesNotExecute() {
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(ID_IN_LOOP_1), "report_1", List.of(ID_IN_LOOP_3)))
			.nodeEnds("getCIs_1", BODY)
			.loopStarts("loop_1", List.of(), rounds(1));
		assertValue("0", run.ask("createCI_1", List.of(0), ID_IN_LOOP_1));
		run.roundEnds("loop_1", List.of(0)).loopEnds("loop_1", List.of());
		assertTheBodyIsInTheBudget();

		run.readsEnd("loop_3");

		assertNoMemoryUsed(budget);
	}

	/** The node with the body and its only reader are in the same LOOP, and the round has not ended. */
	@Test
	void nodeEndedFreesTheMemoryOfTheBodyWhenItIsTheLastReaderInTheRoundOfTheBody() {
		String reference = "{#createCI_1.rs.body.$.items[{#loop_1.index}].id}";
		RunFixture run = runWithLoops(Map.of("closeCI_1", List.of(reference)))
			.loopStarts("loop_1", List.of(), rounds(2))
			.nodeEnds("createCI_1", List.of(1), BODY);
		assertValue("1", run.ask("closeCI_1", List.of(1), reference));
		assertTheBodyIsInTheBudget();

		run.nodeEnds("closeCI_1", List.of(1), json("{\"id\": 1}"));

		assertNoMemoryUsed(budget);
	}

	/** The body is from round 0 of the outer LOOP, and a node in the inner LOOP reads it. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("endsOfTheInnerLoop")
	void loopOrRoundEndedFreesTheMemoryOfTheBodyWhenItsLastReaderIsInTheInnerLoop(String end,
			Consumer<RunFixture> innerLoopEnds) {
		String reference = "{#createCI_1.rs.body.$.items[{#loop_2.index}].id}";
		RunFixture run = runWithLoops(Map.of("createPort_1", List.of(reference)))
			.loopStarts("loop_1", List.of(), rounds(1))
			.nodeEnds("createCI_1", List.of(0), BODY)
			.loopStarts("loop_2", List.of(0), rounds(2));
		assertValue("1", run.ask("createPort_1", List.of(0, 1), reference));
		assertTheBodyIsInTheBudget();

		innerLoopEnds.accept(run);

		assertNoMemoryUsed(budget);
	}

	/** A round or a LOOP that fails ends before its inner LOOP has an end. */
	static Stream<Arguments> endsOfTheInnerLoop() {
		return Stream.of(end("the inner LOOP ended",
				run -> run.roundEnds("loop_2", List.of(0, 0))
					.roundEnds("loop_2", List.of(0, 1))
					.loopEnds("loop_2", List.of(0))),
				end("the round of the outer LOOP ended", run -> run.roundEnds("loop_1", List.of(0))),
				end("the outer LOOP ended", run -> run.loopEnds("loop_1", List.of())));
	}

	private static Arguments end(String name, Consumer<RunFixture> operation) {
		return arguments(name, operation);
	}

	@Test
	void closeFreesTheMemoryAndDeletesEachKeptValueWhenALoopIsOpen() {
		RunFixture run = runThatHasTheBodyInTheBudget();

		run.data().close();

		assertNoMemoryUsed(budget);
		assertEquals(Set.of(), run.data().keptValues());
	}

	/**
	 * The parse of 10,000 objects reads the measure 20 times in the small part of the memory and then 80 times in full, so
	 * the 60th read is in the full parse. The walk of the path through the kept objects reads it more than 200 times. The
	 * test accepts each kind of answer, because the run has ended before it.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "the parse, false, 60", "the walk, true, 20" })
	void closeLeavesNoMemoryInUseWhenAnEvaluationOfTheRunHasNotEnded(String part, boolean parsedBefore, long read)
			throws Exception {
		String path = "{#getCIs_1.rs.body.$.items[*].text[{#loop_1.index}]}";
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(ID_IN_LOOP_1, path)))
			.nodeEnds("getCIs_1", ResponseFixture.jsonOfNumberedItems(0, 10_000, 10))
			.loopStarts("loop_1", List.of(), rounds(1));
		if (parsedBefore) {
			run.ask("createCI_1", List.of(0), ID_IN_LOOP_1);
			memory.allocateBeforeEachRead(0);
		}
		CountDownLatch stopped = memory.stopAtRead(read, release);
		Future<ValueAnswer> question;
		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			question = nodes.submit(() -> run.ask("createCI_1", List.of(0), path));
			try {
				assertTrue(stopped.await(10, TimeUnit.SECONDS), "the evaluation is in " + part);
				run.data().close();
			}
			finally {
				// The close of the executor waits for the end of the question.
				release.countDown();
			}
		}

		assertNotNull(question.get(), "the question ends with an answer");
		assertNoMemoryUsed(budget);
	}

	/** The second close comes when another run has its body in the same budget. */
	@Test
	void closeHasNoEffectWhenTheRunIsClosed() {
		RunFixture run = runThatHasTheBodyInTheBudget();
		run.data().close();
		assertNoMemoryUsed(budget);
		RunFixture other = runThatHasTheBodyInTheBudget();

		run.data().close();

		assertTheBodyIsInTheBudget();
		other.data().close();
		assertNoMemoryUsed(budget);
	}

	/** The value is deleted, so a missing value would be a wrong answer. */
	@Test
	void answerGivesAnErrorAndLeavesNoMemoryInUseWhenTheRunIsClosed() {
		RunFixture run = runThatHasTheBodyInTheBudget();
		RunValues viewOutsideTheLoops = run.data().viewOf("reader_1", List.of());
		run.data().close();

		assertThrowsExactly(IllegalStateException.class, () -> run.ask("createCI_1", List.of(1), ID_IN_LOOP_1));
		assertThrowsExactly(IllegalStateException.class, () -> viewOutsideTheLoops.answer(new ItemValue("url")));

		assertNoMemoryUsed(budget);
	}

	/**
	 * Without the close, each operation is correct at this point, and the end of a node or of a request keeps a value of its
	 * response.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("operationsOfTheEngine")
	void operationGivesAnErrorAndKeepsNoValueWhenTheRunIsClosed(String operation, Consumer<RunFixture> engine) {
		Map<String, List<String>> references = Map.of("closeCI_1",
				List.of("{#createCI_1.rs.body.$.id}", "{#updateCI_1[*].rs.body.$.id}"), "report_1",
				List.of("{#getCIs_1.rs.body.$.id}", "{#loop_3.item.$.id}"));
		engine.accept(runWithLoops(references).loopStarts("loop_1", List.of(), rounds(1)));
		RunFixture run = runWithLoops(references).loopStarts("loop_1", List.of(), rounds(1));

		run.data().close();

		assertThrowsExactly(IllegalStateException.class, () -> engine.accept(run));
		assertEquals(Set.of(), run.data().keptValues());
		assertNoMemoryUsed(budget);
	}

	static Stream<Arguments> operationsOfTheEngine() {
		ReceivedResponse response = json("{\"id\": 4711}");
		return Stream.of(end("the end of a node outside a LOOP", run -> run.nodeEnds("getCIs_1", response)),
				end("the end of a node in a LOOP", run -> run.nodeEnds("createCI_1", List.of(0), response)),
				end("the end of a node without a response", run -> run.nodeEndsWithoutResponse("getCIs_1")),
				end("the end of a request of a divided list",
						run -> run.requestEnds("updateCI_1", List.of(0), 0, response)),
				end("the end of a node with a divided list",
						run -> run.dividedNodeEnds("updateCI_1", List.of(0), 0, false)),
				end("the end of the reads of a node", run -> run.readsEnd("closeCI_1", List.of(0))),
				end("the start of a LOOP", run -> run.loopStarts("loop_3", List.of(), rounds(1))),
				end("the end of a round", run -> run.roundEnds("loop_1", List.of(0))),
				end("the end of a LOOP", run -> run.loopEnds("loop_1", List.of())));
	}

	/**
	 * The operation started before the close, so it gives no error. 2 paths read the body of each node, so the close comes
	 * during the first path, and the second one follows it.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("operationsWithAnEvaluation")
	void operationKeepsNoValueWhenTheRunIsClosedDuringItsEvaluation(String operation, Consumer<RunFixture> engine,
			long read) throws Exception {
		RunFixture run = runWithLoops(Map.of("reader_1", List.of(idAt(0)), "createCI_1", List.of(ID_IN_LOOP_1),
				"closeCI_1",
				List.of("{#createCI_1.rs.body.$.items[0].id}", "{#createCI_1.rs.body.$.items[1].id}",
						"{#updateCI_1[*].rs.body.$.items[0].id}", "{#updateCI_1[*].rs.body.$.items[1].id}"),
				"report_1", List.of("{#loop_3.item.$}")))
			.loopStarts("loop_1", List.of(), rounds(1));
		CountDownLatch inTheEvaluation = memory.stopAtRead(read, release);
		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<?> ended = nodes.submit(() -> engine.accept(run));
			try {
				assertTrue(inTheEvaluation.await(10, TimeUnit.SECONDS), "the operation evaluates a value");
				run.data().close();
			}
			finally {
				release.countDown();
			}
			ended.get(10, TimeUnit.SECONDS);
		}

		assertEquals(Set.of(), run.data().keptValues());
		assertNoMemoryUsed(budget);
	}

	/** The 100th read is in the parse of the body, and the first one is in the text of the element. */
	static Stream<Arguments> operationsWithAnEvaluation() {
		Consumer<RunFixture> outside = run -> run.nodeEnds("getCIs_1", BODY);
		Consumer<RunFixture> inLoop = run -> run.nodeEnds("createCI_1", List.of(0), BODY);
		Consumer<RunFixture> request = run -> run.requestEnds("updateCI_1", List.of(0), 0, BODY);
		Consumer<RunFixture> loop = run -> run.loopStarts("loop_3", List.of(), rounds(1));
		return Stream.of(arguments("the end of a node outside a LOOP", outside, 100),
				arguments("the end of a node in a LOOP", inLoop, 100),
				arguments("the end of a request of a divided list", request, 100),
				arguments("the start of a LOOP", loop, 1));
	}

	/** @return a run whose LOOP has an open round that asked for a value of {@link #BODY} */
	private RunFixture runThatHasTheBodyInTheBudget() {
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(ID_IN_LOOP_1))).nodeEnds("getCIs_1", BODY)
			.loopStarts("loop_1", List.of(), rounds(2));
		assertValue("0", run.ask("createCI_1", List.of(0), ID_IN_LOOP_1));
		assertTheBodyIsInTheBudget();
		return run;
	}

	@Test
	void answerGivesEachRoundItsValueWhenAllRoundsAskAtTheSameTime() throws Exception {
		int rounds = 8;
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(ID_IN_LOOP_1))).nodeEnds("getCIs_1", BODY)
			.loopStarts("loop_1", List.of(), rounds(rounds));
		CyclicBarrier start = new CyclicBarrier(rounds);
		List<Future<ValueAnswer>> answers = new ArrayList<>();
		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			for (int i = 0; i < rounds; i++) {
				int round = i;
				answers.add(nodes.submit(() -> {
					start.await(10, TimeUnit.SECONDS);
					ValueAnswer answer = run.ask("createCI_1", List.of(round), ID_IN_LOOP_1);
					run.roundEnds("loop_1", List.of(round));
					return answer;
				}));
			}
			for (int round = 0; round < rounds; round++) {
				assertValue(Integer.toString(round), answers.get(round).get(10, TimeUnit.SECONDS));
			}
		}

		run.loopEnds("loop_1", List.of());

		assertNoMemoryUsed(budget);
	}

	/** The answer has a value from each of the 2 bodies of the first LOOP. */
	@Test
	void answerGivesTheValueOfEachBodyWhenAReferenceReadsAllRoundsAndHasTheNumberOfARound() {
		String reference = "{#createCI_1[*].rs.body.$.items[{#loop_3.index}].id}";
		RunFixture run = runWithLoops(Map.of("report_1", List.of(reference))).loopStarts("loop_1", List.of(), rounds(2))
			.nodeEnds("createCI_1", List.of(0), BODY)
			.nodeEnds("createCI_1", List.of(1), ResponseFixture.jsonOfNumberedItems(5_000, 1_000, 1_000))
			.roundEnds("loop_1", List.of(0))
			.roundEnds("loop_1", List.of(1))
			.loopEnds("loop_1", List.of())
			.loopStarts("loop_3", List.of(), rounds(2));

		assertValue("[0,5000]", run.ask("report_1", List.of(0), reference));
		assertValue("[1,5001]", run.ask("report_1", List.of(1), reference));
		run.roundEnds("loop_3", List.of(0)).roundEnds("loop_3", List.of(1)).loopEnds("loop_3", List.of());

		assertNoMemoryUsed(budget);
	}

	/** A round gets its value, and it cannot change the value that the next round gets. */
	@Test
	void answerGivesTheSameValueWhenTheCallerChangesTheValueThatItGot() {
		String reference = "{#getCIs_1.rs.body.$.cis[{#loop_1.index}].ips}";
		memory.allocateBeforeEachRead(MB);
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(reference))).nodeEnds("getCIs_1", json(CIS))
			.loopStarts("loop_1", List.of(), rounds(1));

		clear(assertInstanceOf(List.class,
				assertInstanceOf(Value.class, run.ask("createCI_1", List.of(0), reference)).value()));

		assertValue("[\"10.0.0.1\",\"10.0.0.2\"]", run.ask("createCI_1", List.of(0), reference));
		run.roundEnds("loop_1", List.of(0)).loopEnds("loop_1", List.of());
		assertNoMemoryUsed(budget);
	}

	/** A list that refuses the change is correct too. */
	private static void clear(List<?> value) {
		try {
			value.clear();
		}
		catch (UnsupportedOperationException refused) {
			assertEquals(2, value.size());
		}
	}

	/** The reader is in round 1. Each evaluation needs much memory, so also this short body is in the budget. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("definiteParts")
	void nodeEndedKeepsOnlyTheValueAtTheDefinitePartWhenThePathHasTheNumberOfARound(String path, String keptValue,
			String expected) {
		String reference = "{#getCIs_1.rs.body." + path + "}";
		memory.allocateBeforeEachRead(MB);
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(reference))).nodeEnds("getCIs_1", json(CIS));
		Set<String> kept = run.data().keptValues();
		run.loopStarts("loop_1", List.of(), rounds(2));

		ValueAnswer answer = run.ask("createCI_1", List.of(1), reference);
		run.loopEnds("loop_1", List.of());

		assertAll(() -> assertEquals(Set.of(keptValue), kept), () -> assertValue(expected, answer),
				() -> assertNoMemoryUsed(budget));
	}

	/**
	 * The full body stays for the last 4 paths. A deep scan and a list of names can name more than 1 place, so the definite
	 * part before them is the root. The {@code $} in a filter is the full body. In a quoted name, a {@code $} is only a
	 * character.
	 */
	static Stream<Arguments> definiteParts() {
		return Stream.of(
				arguments("$.items[{#loop_1.index}].price",
						"[{\"id\":1,\"price\":1.10},{\"id\":2,\"price\":12345678901234567890123}]",
						"12345678901234567890123"),
				arguments("$.place.names[{#loop_1.index}]", "[\"A\",\"B\"]", "\"B\""),
				arguments("$['place']['names'][{#loop_1.index}]", "[\"A\",\"B\"]", "\"B\""),
				arguments("$['{#loop_1.index}'][{#loop_1.index}]", "[\"a\",\"b\"]", "\"b\""),
				arguments("$['$ref'][{#loop_1.index}]", "[\"c\",\"d\"]", "\"d\""),
				arguments("$.place.names.[{#loop_1.index}]", "[\"A\",\"B\"]", "\"B\""),
				arguments("$.['names'].[{#loop_1.index}]", "[\"Router\",\"Switch\"]", "\"Switch\""),
				arguments("$.cis.[{#loop_1.index}].id", CIS_LIST, "2"),
				arguments("$.cis.[{#loop_1.index}].ips.[{#loop_1.index}]", CIS_LIST, "\"10.0.1.2\""),
				arguments("$.ports[0][{#loop_1.index}]", "[\"eth0\",\"eth1\"]", "\"eth1\""),
				arguments("$.ports[-1][{#loop_1.index}]", "[\"ge0\",\"ge1\"]", "\"ge1\""),
				arguments("$.ports[{#loop_1.index}][{#loop_1.index}]", PORTS, "\"ge1\""),
				arguments("$.ports[*][{#loop_1.index}]", PORTS, "[\"eth1\",\"ge1\"]"),
				arguments("$.cis[{#loop_1.index}].ips[*]", CIS_LIST, "[\"10.0.1.1\",\"10.0.1.2\"]"),
				arguments("$.cis[?(@.id == 2)].ips[{#loop_1.index}]", CIS_LIST, "[\"10.0.1.2\"]"),
				arguments("$.cis[?(@.ips[{#loop_1.index}] == '10.0.1.2')].id", CIS_LIST, "[2]"),
				arguments("$..ips[{#loop_1.index}]", CIS, "[\"10.0.0.2\",\"10.0.1.2\"]"),
				arguments("$['place','names'][{#loop_1.index}]", CIS, "[\"Switch\"]"),
				arguments("$.cis[?(@.id == $.wanted)].ips[{#loop_1.index}]", CIS, "[\"10.0.1.2\"]"),
				arguments("$.cis[{#loop_1.index}].ips[?(@ == $.ip)]", CIS, "[\"10.0.1.2\"]"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$[{#loop_1.index}].id", "$.[{#loop_1.index}].id" })
	void nodeEndedKeepsTheFullBodyWhenTheNumberOfTheRoundIsDirectlyAfterTheRoot(String path) {
		String reference = "{#getCIs_1.rs.body." + path + "}";
		memory.allocateBeforeEachRead(MB);
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(reference))).nodeEnds("getCIs_1", json(CIS_LIST));
		assertEquals(Set.of(CIS_LIST), run.data().keptValues());

		run.loopStarts("loop_1", List.of(), rounds(2));

		assertValue("2", run.ask("createCI_1", List.of(1), reference));
		run.loopEnds("loop_1", List.of());
		assertNoMemoryUsed(budget);
	}

	/** The paths of 2 nodes have 3 definite parts, and 1 of them is in another one. No node reads another value. */
	@Test
	void nodeEndedKeepsTheValueOfEachDefinitePartWhenThePathsHaveDifferentOnes() {
		String name = "{#getCIs_1.rs.body.$.names[{#loop_1.index}]}";
		String port = "{#getCIs_1.rs.body.$.ports[{#loop_1.index}][0]}";
		String portOfTheFirst = "{#getCIs_1.rs.body.$.ports[0][{#loop_1.index}]}";
		memory.allocateBeforeEachRead(MB);
		RunFixture run = runWithLoops(
				Map.of("createCI_1", List.of(name, portOfTheFirst), "closeCI_1", List.of(port, name)))
			.nodeEnds("getCIs_1", json(CIS));
		assertEquals(Set.of("[\"Router\",\"Switch\"]", PORTS, "[\"eth0\",\"eth1\"]"), run.data().keptValues());

		run.loopStarts("loop_1", List.of(), rounds(2));

		assertValue("\"Switch\"", run.ask("createCI_1", List.of(1), name));
		assertValue("\"eth1\"", run.ask("createCI_1", List.of(1), portOfTheFirst));
		assertValue("\"ge0\"", run.ask("closeCI_1", List.of(1), port));
		assertValue("\"Router\"", run.ask("closeCI_1", List.of(0), name));
		run.loopEnds("loop_1", List.of());
		assertNoMemoryUsed(budget);
	}

	/**
	 * The {@code $} in a filter is the full body, also when the path has a definite part before the filter. A path that is
	 * not definite gives a list, also when its definite part has no value, the value {@code null} or a text.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "$.names[?(@ == $.names[{#loop_1.index}])] | [\"Switch\"]",
					"$.unknown[{#loop_1.index}].ports[*] | []", "$.unknown[{#loop_1.index}]['id','title'] | []",
					"$.none[{#loop_1.index}][*] | []", "$.title[{#loop_1.index}][*] | []" })
	void answerGivesTheListOfTheFullBodyWhenThePathWithTheNumberOfARoundIsNotDefinite(String path, String expected) {
		String reference = "{#getCIs_1.rs.body." + path + "}";
		memory.allocateBeforeEachRead(MB);
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(reference))).nodeEnds("getCIs_1", json(CIS))
			.loopStarts("loop_1", List.of(), rounds(2));

		assertValue(expected, run.ask("createCI_1", List.of(1), reference));
		run.loopEnds("loop_1", List.of());
		assertNoMemoryUsed(budget);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$.unknown[{#loop_1.index}].id", "$.none[{#loop_1.index}]", "$.title[{#loop_1.index}]",
			"$.names[{#loop_1.index}].id" })
	void answerGivesNoPlaceWhenTheDefinitePartHasNoSuchPlace(String path) {
		String reference = "{#getCIs_1.rs.body." + path + "}";
		memory.allocateBeforeEachRead(MB);
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(reference))).nodeEnds("getCIs_1", json(CIS))
			.loopStarts("loop_1", List.of(), rounds(2));

		assertEquals(new Missing(MissingReason.NO_PLACE), run.ask("createCI_1", List.of(1), reference));
		run.loopEnds("loop_1", List.of());
		assertNoMemoryUsed(budget);
	}

	/** The kept text of this number has more digits than a number in a body can have. */
	@Test
	void answerKeepsEachDigitWhenThePlaceOfTheRoundHasANumberWithAnExponent() {
		String number = "7".repeat(999) + "e5";
		String reference = "{#getCIs_1.rs.body.$.numbers[{#loop_1.index}]}";
		memory.allocateBeforeEachRead(MB);
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(reference)))
			.nodeEnds("getCIs_1", json("{\"numbers\": [1, " + number + "]}"))
			.loopStarts("loop_1", List.of(), rounds(2));

		ValueAnswer answer = run.ask("createCI_1", List.of(1), reference);

		assertSameDigits(number, assertInstanceOf(Value.class, answer).value());
		run.loopEnds("loop_1", List.of());
		assertNoMemoryUsed(budget);
	}

	/** The start data, a global variable and a request have the same rule as a response. The reader is in round 1. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "{#webhook.body.$.ids[{#loop_1.index}]} | [101,102] | 102",
					"{#webhook.query.$.states[{#loop_1.index}]} | [\"new\",\"open\"] | \"open\"",
					"{#global.teams.$.names[{#loop_1.index}]} | [\"Support\",\"Sales\"] | \"Sales\"",
					"{#getCIs_1.rq.body.$.ids[{#loop_1.index}]} | [201,202] | 202",
					"{#getCIs_1.rq.query.$.states[{#loop_1.index}]} | [\"old\",\"closed\"] | \"closed\"" })
	void runKeepsOnlyTheValueAtTheDefinitePartWhenAnotherKindOfDataHasAPathWithTheNumberOfARound(String reference,
			String keptValue, String expected) {
		memory.allocateBeforeEachRead(MB);
		RunFixture run = RunStartFixture.aStart(Map.of("createCI_1", List.of(reference)))
			.withOrder(ORDER_WITH_LOOPS)
			.withWebhook(new WebhookRequest(Map.of("states", List.of("new", "open"), "page", "7"),
					Map.of("Content-Type", List.of("application/json")), "{\"id\": 4711, \"ids\": [101, 102]}"))
			.withGlobalVariable("teams", Map.of("id", 7, "names", List.of("Support", "Sales")))
			.run(threads)
			.nodeEnds("getCIs_1", RequestFixture.request("""
					{"query": {"states": ["old", "closed"], "page": "8"}, "body": {"id": 4712, "ids": [201, 202]}}"""),
					ResponseFixture.withoutBody());
		Set<String> kept = run.data().keptValues();
		run.loopStarts("loop_1", List.of(), rounds(2));

		ValueAnswer answer = run.ask("createCI_1", List.of(1), reference);
		run.loopEnds("loop_1", List.of());

		assertAll(() -> assertEquals(Set.of(keptValue), kept), () -> assertValue(expected, answer),
				() -> assertNoMemoryUsed(budget));
	}

	/** The evaluations have ended, and each of them took the 1,000 MB of its limit. */
	private void assertTheBodyIsInTheBudget() {
		assertOnlyBodiesUseMemory(budget, BYTES_OF_THE_PARSE, 2 * BYTES_OF_THE_PARSE);
	}

	/** @return how often the end of the node with the response {@link #BODY} reads the measure */
	private long readsAtTheEndOfTheNode(RunFixture run) {
		long before = memory.reads();
		run.nodeEnds("getCIs_1", BODY);
		return memory.reads() - before;
	}

	private static String idAt(int place) {
		return "{#getCIs_1.rs.body.$.items[" + place + "].id}";
	}

	private static String webhookIdAt(int place) {
		return "{#webhook.body.$.items[" + place + "].id}";
	}

	/** @return a run that a webhook with the text of {@link #BODY} started; its last node has the references */
	private RunFixture startWithBody(String... references) {
		return RunStartFixture.aStart(references)
			.withWebhook(new WebhookRequest(Map.of(), BODY.headers(), BODY.body()))
			.run(threads);
	}

	/** @return the list of a LOOP with this number of rounds */
	private static List<Integer> rounds(int number) {
		return IntStream.range(0, number).boxed().toList();
	}

	private static void waitForAnInterrupt() {
		try {
			new CountDownLatch(1).await();
		}
		catch (InterruptedException stopped) {
			Thread.currentThread().interrupt();
		}
	}

	/** @return a run without a LOOP whose last node has the references */
	private RunFixture run(String... references) {
		return RunFixture.start(threads, DEFAULT_LIMITS, references);
	}

	/** @return a run with the references of each node, in which no node ended and no LOOP has a round */
	private RunFixture runWithLoops(Map<String, List<String>> references) {
		return RunFixture.start(threads, DEFAULT_LIMITS, ORDER_WITH_LOOPS, references);
	}

}
