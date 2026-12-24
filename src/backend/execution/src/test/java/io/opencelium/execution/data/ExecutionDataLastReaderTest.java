package io.opencelium.execution.data;

import java.util.ArrayList;
import java.util.HashMap;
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
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertSameDigits;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static io.opencelium.execution.testsupport.fixture.RunFixture.DEFAULT_LIMITS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
 * </ul>
 */
class ExecutionDataLastReaderTest {

	private static final String ID = "{#createCI_1.rs.body.$.id}";

	private static final String TITLE = "{#createCI_1.rs.body.$.title}";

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
		RunValues view = run.data().viewOf("reader_1");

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

	private static void assertNumber(String expected, ValueAnswer answer) {
		assertSameDigits(expected, assertInstanceOf(Value.class, answer).value());
	}

}
