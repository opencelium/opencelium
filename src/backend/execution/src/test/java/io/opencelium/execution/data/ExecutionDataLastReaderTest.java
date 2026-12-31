package io.opencelium.execution.data;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.ocel.ValueQuestion.ItemValue;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fixture.RequestFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertSameDigits;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertValue;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static io.opencelium.execution.testsupport.fixture.RunFixture.DEFAULT_LIMITS;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_LOOPS;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_SCRIPTS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A kept value stays until no node can read it again:
 * <ul>
 * <li>The end of a node ends its reads. An IF node ends its reads after its condition. A node that does not execute has
 * no reads, and it has no result.</li>
 * <li>A value with 2 readers in parallel branches stays until the reads of both end, in each order and also at the same
 * time. A question does not delete the value.</li>
 * <li>A question of a node after the end of its reads is an error of the engine, and not a missing value. A second end
 * of the reads of a node is such an error too.</li>
 * <li>In a LOOP, this applies to each round: the end of a round deletes its element and each value that only the nodes in
 * that round read. The values for a node after the LOOP stay. For 1 selected round, only the value of that round
 * stays.</li>
 * <li>For a node in a LOOP, a value from outside that LOOP stays until the LOOP ends, because each round reads it.</li>
 * <li>For a divided list, the same applies to each request. The last request is known only at the end of the node, so a
 * later request replaces the value for {@code [-1]}. The reads of the node end only after its last request.</li>
 * </ul>
 * The run also keeps the number of the rounds for each reader of a script in a LOOP, until the last reader ends. The tests
 * with a LOOP use the order {@link RunFixture#ORDER_WITH_LOOPS}, and the tests with a script use the order
 * {@link RunFixture#ORDER_WITH_SCRIPTS}.
 */
class ExecutionDataLastReaderTest {

	private static final String ID = "{#createCI_1.rs.body.$.id}";

	private static final String TITLE = "{#createCI_1.rs.body.$.title}";

	private static final String ELEMENT = "{#loop_1.item.$}";

	private static final String OWNER = "{#getCIs_1.rs.body.$.owner}";

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	/** The thread of the evaluations of a test that acts during an evaluation. */
	private final ExecutorService executor = Executors.newSingleThreadExecutor();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	@AfterEach
	void stopTheEvaluations() {
		executor.shutdownNow();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("endsOfTheReads")
	void keptValuesHasNoValueWhenTheReadsOfTheOnlyReaderEnd(String end, Consumer<RunFixture> readerEnds) {
		RunFixture run = run(Map.of("reader_1", List.of(ID)));
		assertEquals(Set.of("4711"), run.data().keptValues());

		readerEnds.accept(run);

		assertEquals(Set.of(), run.data().keptValues());
	}

	/** Each way in which the reads of the node {@code reader_1} end. */
	static Stream<Arguments> endsOfTheReads() {
		return Stream.of(end("the node got a response", run -> run.nodeEnds("reader_1", json("{\"id\": 1}"))),
				end("the node got no response", run -> run.nodeEndsWithoutResponse("reader_1")),
				end("the IF node has its condition, or the node does not execute", run -> run.readsEnd("reader_1")));
	}

	private static Arguments end(String name, Consumer<RunFixture> readerEnds) {
		return arguments(name, readerEnds);
	}

	@ParameterizedTest(name = "{0} ends before {1}")
	@CsvSource({ "branch_1, branch_2", "branch_2, branch_1" })
	void keptValuesHasTheValueUntilBothReadersEndWhenTheyAreInParallelBranches(String first, String second) {
		RunFixture run = run(Map.of("branch_1", List.of(ID), "branch_2", List.of(ID)));

		run.nodeEnds(first, json("{\"id\": 1}"));

		assertAll(() -> assertEquals(Set.of("4711"), run.data().keptValues()),
				() -> assertNumber("4711", run.ask(second, ID)));

		run.nodeEnds(second, json("{\"id\": 2}"));

		assertEquals(Set.of(), run.data().keptValues());
	}

	/** Each reader asks and ends on its own thread, as the nodes of 16 parallel branches do. */
	@RepeatedTest(20)
	void keptValuesHasNoValueWhenAllReadersEndAtTheSameTime() throws Exception {
		int branches = 16;
		Map<String, List<String>> references = new HashMap<>();
		for (int i = 0; i < branches; i++) {
			references.put("branch_" + i, List.of(ID));
		}
		RunFixture run = run(references);
		CyclicBarrier start = new CyclicBarrier(branches);
		List<Future<ValueAnswer>> answers = new ArrayList<>();
		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			for (String branch : references.keySet()) {
				answers.add(nodes.submit(() -> {
					start.await(10, TimeUnit.SECONDS);
					ValueAnswer answer = run.ask(branch, ID);
					run.readsEnd(branch);
					return answer;
				}));
			}
			for (Future<ValueAnswer> answer : answers) {
				assertNumber("4711", answer.get(10, TimeUnit.SECONDS));
			}
		}

		assertEquals(Set.of(), run.data().keptValues());
	}

	/** A node can have the same reference in 2 texts of its request. */
	@Test
	void answerGivesTheValueAgainWhenTheNodeAsksTwoTimesBeforeItsEnd() {
		RunFixture run = run(Map.of("reader_1", List.of(ID, ID)));

		assertAll(() -> assertNumber("4711", run.ask(ID)), () -> assertNumber("4711", run.ask(ID)),
				() -> assertEquals(Set.of("4711"), run.data().keptValues()));
	}

	@Test
	void readsEndedDeletesTheValueWhenOnlyANodeThatDoesNotExecuteReadsIt() {
		RunFixture run = run(Map.of("skipped_1", List.of(ID, TITLE), "reader_1", List.of(ID)));
		assertEquals(Set.of("4711", "\"Router\""), run.data().keptValues());

		run.readsEnd("skipped_1");

		assertAll(() -> assertEquals(Set.of("4711"), run.data().keptValues()),
				() -> assertNumber("4711", run.ask(ID)));
	}

	@Test
	void answerGivesNotExecutedWhenTheNodeOfTheReferenceDoesNotExecute() {
		RunFixture run = run(Map.of("skipped_1", List.of(ID), "reader_1", List.of("{#skipped_1.rs.body.$.id}")));

		run.readsEnd("skipped_1");

		assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask("{#skipped_1.rs.body.$.id}"));
	}

	/** The end of a node deletes the values that only this node read, and it keeps the values of its own response. */
	@Test
	void nodeEndedKeepsItsOwnValuesWhenItEndsTheLastReadOfAnotherNode() {
		RunFixture run = run(
				Map.of("getCI_1", List.of(ID), "reader_1", List.of("{#getCI_1.rs.body.$.title}")));

		run.nodeEnds("getCI_1", json("{\"id\": 4712, \"title\": \"Switch\"}"));

		assertAll(() -> assertEquals(Set.of("\"Switch\""), run.data().keptValues()),
				() -> assertEquals(new Value("Switch", false), run.ask("{#getCI_1.rs.body.$.title}")));
	}

	/** The value is still there for the other reader, and the reference permits a missing value. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("endsOfTheReads")
	void answerThrowsIllegalStateExceptionWhenTheReadsOfTheNodeEnded(String end, Consumer<RunFixture> readerEnds) {
		String credential = "Credential-" + UUID.randomUUID();
		String reference = "{#login_1.rs.body.$.token?}";
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS, Map.of("reader_1", List.of(reference), "reader_2", List.of(reference)))
			.nodeEnds("login_1", json("{\"token\": \"" + credential + "\"}"));

		readerEnds.accept(run);

		IllegalStateException refused = assertThrows(IllegalStateException.class,
				() -> run.ask("reader_1", reference));
		assertAll(() -> assertFalse(String.valueOf(refused.getMessage()).contains(credential), "a value in the message"),
				() -> assertEquals(new Value(credential, false), run.ask("reader_2", reference)));
	}

	/** The engine can still have the view of the node, and a placeholder is a question too. */
	@Test
	void answerThrowsIllegalStateExceptionWhenAViewAsksForAnItemAfterTheReadsOfTheNodeEnded() {
		RunFixture run = run(Map.of("reader_1", List.of(ID)));
		RunValues view = run.data().viewOf("reader_1", List.of());

		run.nodeEnds("reader_1", json("{\"id\": 1}"));

		assertThrows(IllegalStateException.class, () -> view.answer(new ItemValue("url")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("endsOfTheReads")
	void readsEndedThrowsIllegalStateExceptionWhenTheReadsOfTheNodeEnded(String end,
			Consumer<RunFixture> readerEnds) {
		RunFixture run = run(Map.of("reader_1", List.of(ID)));
		readerEnds.accept(run);

		assertThrows(IllegalStateException.class, () -> run.readsEnd("reader_1"));
	}

	@Test
	void nodeEndedThrowsIllegalStateExceptionAndKeepsNoValueWhenTheNodeDoesNotExecute() {
		RunFixture run = run(Map.of("reader_1", List.of("{#skipped_1.rs.body.$.id}")));
		run.readsEnd("skipped_1");

		assertThrows(IllegalStateException.class, () -> run.nodeEnds("skipped_1", json("{\"id\": 4711}")));

		assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask("{#skipped_1.rs.body.$.id}"));
	}

	/**
	 * The memory measure is a part of each evaluation, so the only reader ends while the run evaluates its path. A run
	 * that holds a lock during the evaluation does not come to the end of this test.
	 */
	@Test
	@Timeout(30)
	void nodeEndedKeepsNoValueWhenTheLastReaderEndsDuringTheEvaluation() {
		RunFixture run = runThatDoesDuringAnEvaluation(started -> started.readsEnd("skipped_1"),
				Map.of("skipped_1", List.of(ID), "reader_1", List.of(TITLE)));

		run.nodeEnds("createCI_1", json("{\"id\": 4711, \"title\": \"Router\"}"));

		assertAll(() -> assertEquals(Set.of("\"Router\""), run.data().keptValues()),
				() -> assertEquals(new Value("Router", false), run.ask(TITLE)));
	}

	/** The second end comes while the run evaluates the path for the first one. */
	@Test
	@Timeout(30)
	void nodeEndedThrowsIllegalStateExceptionWhenTheNodeEndsAgainDuringTheEvaluation() {
		AtomicReference<IllegalStateException> refused = new AtomicReference<>();
		RunFixture run = runThatDoesDuringAnEvaluation(
				started -> refused.set(assertThrows(IllegalStateException.class,
						() -> started.nodeEnds("createCI_1", json("{\"id\": 4712}")))),
				Map.of("reader_1", List.of(ID)));

		run.nodeEnds("createCI_1", json("{\"id\": 4711}"));

		assertAll(() -> assertNotNull(refused.get(), "the second end"),
				() -> assertEquals(Set.of("4711"), run.data().keptValues()),
				() -> assertNumber("4711", run.ask(ID)));
	}

	/**
	 * The cancelled node does not read again, so the value that only this node read is deleted. The status code needs no
	 * evaluation, so the first evaluation is the one of the title. It waits until the cancelled node stops it.
	 */
	@Test
	@Timeout(30)
	void keptValuesHasNoValueWhenTheOnlyReaderIsCancelledAtItsEnd() {
		Thread node = Thread.currentThread();
		RunFixture run = runThatDoesDuringAnEvaluation(_ -> {
			node.interrupt();
			waitForAnInterrupt();
		}, Map.of("getCI_1", List.of("{#createCI_1.rs.status}"), "reader_1", List.of("{#getCI_1.rs.body.$.title}")));
		run.nodeEnds("createCI_1", json("{\"id\": 4711}"));
		assertEquals(Set.of("200"), run.data().keptValues());

		try {
			assertThrows(CancellationException.class,
					() -> run.nodeEnds("getCI_1", json("{\"title\": \"Switch\"}")));
		}
		finally {
			// The next test uses this thread.
			Thread.interrupted();
		}

		assertEquals(Set.of(), run.data().keptValues());
	}

	/** The run holds each element as a value of its own, and no node has ended. */
	@Test
	void roundEndedDeletesOnlyTheElementOfItsRoundWhenTheLoopHasAnotherRound() {
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(ELEMENT))).loopStarts("loop_1", List.of(),
				"[\"eth0\", \"eth1\"]");
		assertEquals(Set.of("\"eth0\"", "\"eth1\""), run.data().keptValues());

		run.roundEnds("loop_1", List.of(0));

		assertAll(() -> assertEquals(Set.of("\"eth1\""), run.data().keptValues()),
				() -> assertValue("\"eth1\"", run.ask("createCI_1", List.of(1), ELEMENT)));

		run.roundEnds("loop_1", List.of(1));

		assertEquals(Set.of(), run.data().keptValues());
	}

	/** The memory of the element becomes free only when no part of the run holds it. */
	@Test
	void roundEndedHoldsNoElementOfItsRoundWhenTheLoopHasAnotherRound() {
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(ELEMENT)));
		WeakReference<Object> element = firstElementOfTheStartedLoop(run);

		run.roundEnds("loop_1", List.of(0));
		for (int i = 0; i < 20 && !element.refersTo(null); i++) {
			System.gc();
		}

		assertTrue(element.refersTo(null), "the run holds no element of the round");
		assertValue("\"eth1\"", run.ask("createCI_1", List.of(1), ELEMENT));
	}

	/** A method of its own, so that no variable of the test holds the element. */
	private static WeakReference<Object> firstElementOfTheStartedLoop(RunFixture run) {
		Object element = new ArrayList<>(List.of("eth0"));
		run.loopStarts("loop_1", List.of(), List.of(element, "eth1"));
		return new WeakReference<>(element);
	}

	/** The start of the LOOP is the end of the reads of the LOOP node, so only the elements stay. */
	@Test
	void loopStartedDeletesTheListOfTheResponseWhenOnlyTheLoopReadsIt() {
		String list = "{#getCIs_1.rs.body.$.names}";
		RunFixture run = runWithLoops(Map.of("loop_1", List.of(list), "createCI_1", List.of(ELEMENT)))
			.nodeEnds("getCIs_1", json("{\"names\": [\"Router\", \"Switch\"]}"));
		assertEquals(Set.of("[\"Router\",\"Switch\"]"), run.data().keptValues());

		run.loopStarts("loop_1", List.of(), assertInstanceOf(List.class,
				assertInstanceOf(Value.class, run.ask("loop_1", list)).value()));

		assertAll(() -> assertEquals(Set.of("\"Router\"", "\"Switch\""), run.data().keptValues()),
				() -> assertThrows(IllegalStateException.class, () -> run.ask("loop_1", list)));
	}

	@Test
	void roundEndedKeepsOnlyTheValuesForANodeAfterTheLoopWhenANodeInTheLoopReadsOtherValues() {
		String each = "{#createCI_1[*].rs.body.$.id}";
		RunFixture run = runWithLoops(Map.of("closeCI_1", List.of(TITLE), "reader_1", List.of(each)))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101, \"title\": \"Router\"}"))
			.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102, \"title\": \"Switch\"}"));

		run.roundEnds("loop_1", List.of(0));

		assertAll(() -> assertFalse(run.data().keptValues().contains("\"Router\""), "the title of round 0"),
				() -> assertTrue(run.data().keptValues().containsAll(Set.of("101", "102")), "the id of each round"),
				() -> assertValue("\"Switch\"", run.ask("closeCI_1", List.of(1), TITLE)));

		run.roundEnds("loop_1", List.of(1)).loopEnds("loop_1", List.of());

		assertAll(() -> assertEquals(Set.of("101", "102"), run.data().keptValues()),
				() -> assertValue("[101,102]", run.ask(each)));

		run.nodeEnds("reader_1", json("{\"id\": 1}"));

		assertEquals(Set.of(), run.data().keptValues());
	}

	/** The LOOP has 3 rounds, and its node gets the id 101, 102 and 103. No node in the LOOP reads an id. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("selectedRounds")
	void keptValuesHasOnlyTheValueOfTheSelectedRoundWhenTheNodeAfterTheLoopSelectsOne(String selector,
			Set<String> afterTwoRounds, Set<String> afterTheLoop) {
		RunFixture run = runWithLoops(
				Map.of("reader_1", List.of("{#createCI_1" + selector + ".rs.body.$.id}")))
			.loopStarts("loop_1", List.of(), "[1, 2, 3]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"))
			.roundEnds("loop_1", List.of(0))
			.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102}"))
			.roundEnds("loop_1", List.of(1));
		assertEquals(afterTwoRounds, keptIds(run));

		run.nodeEnds("createCI_1", List.of(2), json("{\"id\": 103}"))
			.roundEnds("loop_1", List.of(2))
			.loopEnds("loop_1", List.of());

		assertEquals(afterTheLoop, run.data().keptValues());
	}

	/** @return the kept values without the element of the round that has not ended */
	private static Set<String> keptIds(RunFixture run) {
		Set<String> ids = new HashSet<>(run.data().keptValues());
		ids.retainAll(Set.of("101", "102", "103"));
		return ids;
	}

	static Stream<Arguments> selectedRounds() {
		return Stream.of(arguments("[0]", Set.of("101"), Set.of("101")),
				arguments("[1]", Set.of("102"), Set.of("102")), arguments("[-1]", Set.of(), Set.of("103")),
				arguments("[7]", Set.of(), Set.of()),
				arguments("[*]", Set.of("101", "102"), Set.of("101", "102", "103")));
	}

	/** The 2 LOOPs have 2 rounds each. Each of the 4 values has another id. */
	@Test
	void keptValuesHasOnlyTheValueOfTheSelectedRoundsWhenTheNodeIsInALoopInALoop() {
		RunFixture run = runWithLoops(Map.of("reader_1", List.of("{#createPort_1[0][-1].rs.body.$.id}")))
			.loopStarts("loop_1", List.of(), "[1, 2]");
		for (int outer = 0; outer < 2; outer++) {
			run.loopStarts("loop_2", List.of(outer), "[1, 2]")
				.nodeEnds("createPort_1", List.of(outer, 0), json("{\"id\": " + (201 + 10 * outer) + "}"))
				.nodeEnds("createPort_1", List.of(outer, 1), json("{\"id\": " + (202 + 10 * outer) + "}"))
				.roundEnds("loop_2", List.of(outer, 0))
				.roundEnds("loop_2", List.of(outer, 1))
				.loopEnds("loop_2", List.of(outer))
				.roundEnds("loop_1", List.of(outer));
		}
		run.loopEnds("loop_1", List.of());

		assertEquals(Set.of("202"), run.data().keptValues());
	}

	/** The nodes of the 2 rounds end, but each round of the LOOP could read the value. */
	@Test
	void keptValuesHasTheValueFromOutsideTheLoopUntilTheLoopEndsWhenANodeInTheLoopReadsIt() {
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(OWNER)))
			.nodeEnds("getCIs_1", json("{\"owner\": \"admin\"}"))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"))
			.roundEnds("loop_1", List.of(0));

		assertAll(() -> assertTrue(run.data().keptValues().contains("\"admin\""), "the value after round 0"),
				() -> assertValue("\"admin\"", run.ask("createCI_1", List.of(1), OWNER)));

		run.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102}")).roundEnds("loop_1", List.of(1));

		assertEquals(Set.of("\"admin\""), run.data().keptValues());

		run.loopEnds("loop_1", List.of());

		assertEquals(Set.of(), run.data().keptValues());
	}

	/**
	 * The value is from outside the 2 LOOPs. The inner LOOP ends 1 time in each round of the outer LOOP, and a later round
	 * of the outer LOOP reads the value again.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("endsOfTheInnerLoopInRound0")
	void keptValuesHasTheValueFromOutsideUntilTheOuterLoopEndsWhenANodeInTheInnerLoopReadsIt(String description,
			Consumer<RunFixture> innerLoopEnds, List<String> laterReferences, Set<String> afterTheOuterLoop) {
		RunFixture run = runWithLoops(Map.of("createPort_1", List.of(OWNER), "reader_1", laterReferences))
			.nodeEnds("getCIs_1", json("{\"owner\": \"admin\"}"))
			.loopStarts("loop_1", List.of(), "[1, 2]");

		innerLoopEnds.accept(run);
		run.roundEnds("loop_1", List.of(0)).loopStarts("loop_2", List.of(1), "[1]");

		assertValue("\"admin\"", run.ask("createPort_1", List.of(1, 0), OWNER));

		run.roundEnds("loop_2", List.of(1, 0)).loopEnds("loop_2", List.of(1)).roundEnds("loop_1", List.of(1));

		assertEquals(Set.of("\"admin\""), run.data().keptValues());

		run.loopEnds("loop_1", List.of());

		assertEquals(afterTheOuterLoop, run.data().keptValues());

		run.readsEnd("reader_1");

		assertEquals(Set.of(), run.data().keptValues());
	}

	static Stream<Arguments> endsOfTheInnerLoopInRound0() {
		Consumer<RunFixture> withARound = run -> run.loopStarts("loop_2", List.of(0), "[1]")
			.roundEnds("loop_2", List.of(0, 0))
			.loopEnds("loop_2", List.of(0));
		Consumer<RunFixture> withoutAnExecution = run -> run.readsEnd("loop_2", List.of(0));
		return Stream.of(arguments("the inner LOOP has a round", withARound, List.of(), Set.of()),
				arguments("the inner LOOP does not execute", withoutAnExecution, List.of(), Set.of()),
				arguments("a node after the LOOP reads the value too", withARound, List.of(OWNER),
						Set.of("\"admin\"")));
	}

	/** Each round needs another place of the list, so the run keeps the full list for the LOOP, and not the full body. */
	@Test
	void keptValuesHasOnlyTheListUntilTheLoopEndsWhenThePathHasTheNumberOfTheRound() {
		String reference = "{#getCIs_1.rs.body.$.names[{#loop_1.index}]}";
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(reference)))
			.nodeEnds("getCIs_1", json("{\"id\":4711,\"names\":[\"Router\",\"Switch\"]}"))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.roundEnds("loop_1", List.of(0))
			.roundEnds("loop_1", List.of(1));
		assertEquals(Set.of("[\"Router\",\"Switch\"]"), run.data().keptValues());

		run.loopEnds("loop_1", List.of());

		assertEquals(Set.of(), run.data().keptValues());
	}

	/** The value of round 0 of the outer LOOP is outside the inner LOOP. */
	@Test
	void loopEndedDeletesOnlyTheValueOfItsOuterRoundWhenANodeInTheInnerLoopReadsTheOuterLoop() {
		RunFixture run = runWithLoops(Map.of("createPort_1", List.of(ID))).loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"))
			.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102}"))
			.loopStarts("loop_2", List.of(0), "[1]")
			.nodeEnds("createPort_1", List.of(0, 0), json("{\"id\": 1}"))
			.roundEnds("loop_2", List.of(0, 0));
		assertTrue(run.data().keptValues().contains("101"), "the value until the inner LOOP ends");

		run.loopEnds("loop_2", List.of(0));

		assertFalse(run.data().keptValues().contains("101"), "the value of round 0");
		assertTrue(run.data().keptValues().contains("102"), "the value of round 1");
	}

	@Test
	void readsEndedDeletesTheValuesOfTheInnerRoundsOnlyOfItsOuterRoundWhenANodeOfTheOuterLoopReadsThem() {
		String each = "{#createPort_1[*].rs.body.$.id}";
		RunFixture run = runWithLoops(Map.of("closeCI_1", List.of(each))).loopStarts("loop_1", List.of(), "[1, 2]")
			.loopStarts("loop_2", List.of(0), "[1]")
			.nodeEnds("createPort_1", List.of(0, 0), json("{\"id\": 201}"))
			.roundEnds("loop_2", List.of(0, 0))
			.loopEnds("loop_2", List.of(0))
			.loopStarts("loop_2", List.of(1), "[1]")
			.nodeEnds("createPort_1", List.of(1, 0), json("{\"id\": 202}"))
			.roundEnds("loop_2", List.of(1, 0))
			.loopEnds("loop_2", List.of(1));
		assertTrue(run.data().keptValues().containsAll(Set.of("201", "202")), "the values after the inner LOOPs");

		run.readsEnd("closeCI_1", List.of(0));

		assertFalse(run.data().keptValues().contains("201"), "the value of outer round 0");
		assertValue("[202]", run.ask("closeCI_1", List.of(1), each));
	}

	/** The condition of the IF is false in round 0 and true in round 1. */
	@Test
	void readsEndedDeletesTheValueOnlyOfItsRoundWhenTheReaderIsInAnIfInALoop() {
		RunFixture run = runWithLoops(Map.of("updateCI_1", List.of(ID))).loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"))
			.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102}"));

		run.readsEnd("updateCI_1", List.of(0));

		assertAll(() -> assertFalse(run.data().keptValues().contains("101"), "the value of round 0"),
				() -> assertValue("102", run.ask("updateCI_1", List.of(1), ID)));

		run.nodeEnds("updateCI_1", List.of(1), json("{\"id\": 1}"));

		assertFalse(run.data().keptValues().contains("102"), "the value of round 1");
	}

	@ParameterizedTest(name = "{0} ends before {1}")
	@CsvSource({ "tagCI_1, mailCI_1", "mailCI_1, tagCI_1" })
	void keptValuesHasTheValueOfTheRoundUntilBothReadersEndWhenTheyAreInParallelBranchesInALoop(String first,
			String second) {
		RunFixture run = runWithLoops(Map.of("tagCI_1", List.of(ID), "mailCI_1", List.of(ID)))
			.loopStarts("loop_1", List.of(), "[1]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"));

		run.readsEnd(first, List.of(0));

		assertValue("101", run.ask(second, List.of(0), ID));

		run.readsEnd(second, List.of(0));

		assertFalse(run.data().keptValues().contains("101"), "the value after the last reader");
	}

	/** The later LOOP can ask for each round of the first one, so all values stay until the later LOOP ends. */
	@Test
	void keptValuesHasTheValueOfEachRoundUntilTheLaterLoopEndsWhenTheSelectorIsAnIndex() {
		RunFixture run = runWithLoops(Map.of("report_1", List.of("{#createCI_1[{#loop_3.index}].rs.body.$.id}")))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"))
			.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102}"))
			.roundEnds("loop_1", List.of(0))
			.roundEnds("loop_1", List.of(1))
			.loopEnds("loop_1", List.of())
			.loopStarts("loop_3", List.of(), "[\"a\"]")
			.roundEnds("loop_3", List.of(0));
		assertEquals(Set.of("101", "102"), run.data().keptValues());

		run.loopEnds("loop_3", List.of());

		assertEquals(Set.of(), run.data().keptValues());
	}

	/** The script reads the value as each other node does, and the end of its reads is the last one. */
	@Test
	void keptValuesHasNoValueWhenTheReadsOfTheOnlyReaderEndAndTheReaderIsAScript() {
		RunFixture run = RunFixture.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_SCRIPTS, Map.of("script_1", List.of(OWNER)))
			.nodeEnds("getCIs_1", json("{\"owner\": \"admin\"}"));
		assertEquals(Set.of("\"admin\""), run.data().keptValues());

		run.readsEnd("script_1");

		assertEquals(Set.of(), run.data().keptValues());
		assertThrows(IllegalStateException.class, () -> run.ask("script_1", OWNER));
	}

	/** Without the number of the rounds, the second reader would get no list. */
	@Test
	void answerGivesTheListOfTheRoundsToTheSecondReaderOfAScriptWhenTheFirstReaderEnded() {
		String reference = "{#script_2[*].result}";
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_SCRIPTS,
					Map.of("reader_2", List.of(reference), "reader_1", List.of(reference)))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.roundEnds("loop_1", List.of(0))
			.roundEnds("loop_1", List.of(1))
			.loopEnds("loop_1", List.of());

		run.nodeEnds("reader_2", json("{\"id\": 1}"));

		assertAll(() -> assertValue("[null,null]", run.ask("reader_1", reference)),
				() -> assertThrows(IllegalStateException.class, () -> run.ask("reader_2", reference)));
	}

	/** Each round of the later LOOP can read the result, so the end of the reader in round 0 is not the last one. */
	@Test
	void answerGivesTheListOfTheRoundsInEachRoundOfALaterLoopWhenTheReaderOfAScriptIsInIt() {
		String reference = "{#script_2[*].result}";
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_SCRIPTS, Map.of("report_1", List.of(reference)))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.roundEnds("loop_1", List.of(0))
			.roundEnds("loop_1", List.of(1))
			.loopEnds("loop_1", List.of())
			.loopStarts("loop_3", List.of(), "[1, 2]");
		assertValue("[null,null]", run.ask("report_1", List.of(0), reference));

		run.nodeEnds("report_1", List.of(0), json("{\"id\": 1}")).roundEnds("loop_3", List.of(0));

		assertValue("[null,null]", run.ask("report_1", List.of(1), reference));
	}

	/** The nodes in the LOOP have no round, so the end of the LOOP is the only write for them. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("loopsWithoutARound")
	void keptValuesHasNoValueForTheNodesInTheLoopWhenTheLoopHasNoRound(String description,
			Consumer<RunFixture> loopEnds) {
		RunFixture run = runWithLoops(Map.of("report_1", List.of(OWNER))).nodeEnds("getCIs_1",
				json("{\"owner\": \"admin\"}"));
		assertEquals(Set.of("\"admin\""), run.data().keptValues());

		loopEnds.accept(run);

		assertEquals(Set.of(), run.data().keptValues());
	}

	static Stream<Arguments> loopsWithoutARound() {
		return Stream.of(end("the LOOP does not execute", run -> run.readsEnd("loop_3", List.of())),
				end("the list is empty",
						run -> run.loopStarts("loop_3", List.of(), "[]").loopEnds("loop_3", List.of())));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("endsOfTheReadsInRound0")
	void answerThrowsIllegalStateExceptionOnlyInTheRoundWhoseReadsEnded(String description,
			Consumer<RunFixture> readsEnd) {
		RunFixture run = runWithLoops(Map.of("closeCI_1", List.of(ID))).loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"))
			.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102}"));

		readsEnd.accept(run);

		assertAll(
				() -> assertThrows(IllegalStateException.class, () -> run.ask("closeCI_1", List.of(0), ID)),
				() -> assertValue("102", run.ask("closeCI_1", List.of(1), ID)));
	}

	static Stream<Arguments> endsOfTheReadsInRound0() {
		return Stream.of(end("the node ended", run -> run.nodeEnds("closeCI_1", List.of(0), json("{\"id\": 1}"))),
				end("the round ended", run -> run.roundEnds("loop_1", List.of(0))));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("selectedRequests")
	void keptValuesHasOnlyTheValueOfTheSelectedRequestWhenALaterNodeSelectsOne(String selector,
			Set<String> afterTheFirst, Set<String> afterTheSecond, Set<String> afterTheThird) {
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS, "{#createCI_1" + selector + ".rs.body.$.id}")
			.requestEnds("createCI_1", List.of(), 0, json("{\"id\": 101, \"title\": \"Router\"}"));
		assertEquals(afterTheFirst, run.data().keptValues());

		run.requestEnds("createCI_1", List.of(), 1, json("{\"id\": 102, \"title\": \"Switch\"}"));
		assertEquals(afterTheSecond, run.data().keptValues());

		run.requestEnds("createCI_1", List.of(), 2, json("{\"id\": 103, \"title\": \"Server\"}"))
			.dividedNodeEnds("createCI_1", List.of(), 3, false);
		assertEquals(afterTheThird, run.data().keptValues());

		run.readsEnd("reader_1");
		assertEquals(Set.of(), run.data().keptValues());
	}

	static Stream<Arguments> selectedRequests() {
		return Stream.of(arguments("[0]", Set.of("101"), Set.of("101"), Set.of("101")),
				arguments("[1]", Set.of(), Set.of("102"), Set.of("102")),
				arguments("[-1]", Set.of("101"), Set.of("102"), Set.of("103")),
				arguments("[7]", Set.of(), Set.of(), Set.of()),
				arguments("[*]", Set.of("101"), Set.of("101", "102"), Set.of("101", "102", "103")));
	}

	/** The value of the request before it would be the one of another part of the list. */
	@Test
	void keptValuesHasNoValueOfAnEarlierRequestWhenTheLastOneHasNoResponse() {
		String last = "{#createCI_1[-1].rs.body.$.id}";
		RunFixture run = RunFixture.start(THREADS, DEFAULT_LIMITS, last)
			.requestEnds("createCI_1", List.of(), 0, json("{\"id\": 101}"))
			.requestFails("createCI_1", List.of(), 1, RequestFixture.request("{}"), null)
			.dividedNodeEnds("createCI_1", List.of(), 2, true);

		assertAll(() -> assertEquals(Set.of(), run.data().keptValues()),
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(last)));
	}

	/** The header with a secret global variable gets its value again at each request. */
	@Test
	void dividedNodeEndedEndsTheReadsOfTheNodeOnlyAfterItsLastRequest() {
		String owner = "{#login_1.rs.body.$.owner}";
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS,
					Map.of("createCI_1", List.of(owner), "reader_1", List.of("{#createCI_1[*].rs.body.$.id}")))
			.nodeEnds("login_1", json("{\"owner\": \"admin\"}"))
			.requestEnds("createCI_1", List.of(), 0, json("{\"id\": 101}"))
			.requestEnds("createCI_1", List.of(), 1, json("{\"id\": 102}"));

		assertAll(() -> assertEquals(Set.of("\"admin\"", "101", "102"), run.data().keptValues()),
				() -> assertValue("\"admin\"", run.ask("createCI_1", owner)));

		run.dividedNodeEnds("createCI_1", List.of(), 2, false);

		assertAll(() -> assertEquals(Set.of("101", "102"), run.data().keptValues()),
				() -> assertThrows(IllegalStateException.class, () -> run.ask("createCI_1", owner)));
	}

	@Test
	void roundEndedDeletesOnlyTheRequestsThatNoNodeAfterTheLoopReadsWhenADividedNodeIsInTheLoop() {
		String each = "{#createCI_1[*].rs.body.$.id}";
		String last = "{#createCI_1[*][-1].rs.body.$.id}";
		RunFixture run = runWithLoops(Map.of("closeCI_1", List.of(each), "reader_1", List.of(last)))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.requestEnds("createCI_1", List.of(0), 0, json("{\"id\": 101}"))
			.requestEnds("createCI_1", List.of(0), 1, json("{\"id\": 102}"))
			.dividedNodeEnds("createCI_1", List.of(0), 2, false)
			.requestEnds("createCI_1", List.of(1), 0, json("{\"id\": 201}"))
			.requestEnds("createCI_1", List.of(1), 1, json("{\"id\": 202}"))
			.dividedNodeEnds("createCI_1", List.of(1), 2, false)
			.roundEnds("loop_1", List.of(0));

		assertAll(() -> assertFalse(run.data().keptValues().contains("101"), "the first request of round 0"),
				() -> assertTrue(run.data().keptValues().contains("102"), "the last request of round 0"),
				() -> assertValue("[201,202]", run.ask("closeCI_1", List.of(1), each)));

		run.roundEnds("loop_1", List.of(1)).loopEnds("loop_1", List.of());

		assertAll(() -> assertEquals(Set.of("102", "202"), run.data().keptValues()),
				() -> assertValue("[102,202]", run.ask(last)));
	}

	private static void waitForAnInterrupt() {
		try {
			new CountDownLatch(1).await();
		}
		catch (InterruptedException stopped) {
			Thread.currentThread().interrupt();
		}
	}

	/** @return a run that does the action 1 time, on the thread of its first evaluation */
	private RunFixture runThatDoesDuringAnEvaluation(Consumer<RunFixture> action,
			Map<String, List<String>> references) {
		AtomicReference<RunFixture> run = new AtomicReference<>();
		AtomicBoolean done = new AtomicBoolean();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> {
			if (done.compareAndSet(false, true)) {
				action.accept(run.get());
			}
			return 0L;
		});
		run.set(RunFixture.start(threads, DEFAULT_LIMITS, references));
		return run.get();
	}

	/** @return a run with the references of each node, in which the node {@code createCI_1} ended */
	private static RunFixture run(Map<String, List<String>> references) {
		return RunFixture.start(THREADS, DEFAULT_LIMITS, references)
			.nodeEnds("createCI_1", json("{\"id\": 4711, \"title\": \"Router\"}"));
	}

	/** @return a run with the references of each node, in which no node ended and no LOOP has a round */
	private static RunFixture runWithLoops(Map<String, List<String>> references) {
		return RunFixture.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_LOOPS, references);
	}

	private static void assertNumber(String expected, ValueAnswer answer) {
		assertSameDigits(expected, assertInstanceOf(Value.class, answer).value());
	}

}
