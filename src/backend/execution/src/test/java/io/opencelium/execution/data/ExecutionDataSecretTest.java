package io.opencelium.execution.data;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

import com.fasterxml.jackson.core.util.BufferRecycler;
import com.fasterxml.jackson.core.util.JsonRecyclerPools;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueAnswer.AboveLimit;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.ocel.ValueAnswer.SecretInRequest;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.testsupport.fixture.RunFixture;
import io.opencelium.execution.testsupport.fixture.RunStartFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertSecretValue;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertValue;
import static io.opencelium.execution.testsupport.fixture.RequestFixture.request;
import static io.opencelium.execution.testsupport.fixture.RequestFixture.requestWithSecretIn;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.withoutBody;
import static io.opencelium.execution.testsupport.fixture.RunFixture.DEFAULT_LIMITS;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_LOOPS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The run protects the plaintext of a secret global variable:
 * <ul>
 * <li>Each value from a secret global variable has the secret mark, with each path. The plaintext is a text, also when it
 * looks like another JSON value, like a placeholder or like a reference. So a definite path in it and a filter directly
 * on it find no place, and a wildcard gives an empty list.</li>
 * <li>The engine gives an operation for the plaintext. The run calls it only for a question, and it keeps no plaintext
 * between 2 questions. The rules of a kept value apply too: only a node with the reference gets the value, only until its
 * reads end, and the variable is the one of the start.</li>
 * <li>A plaintext above the limit of a body gives an error that names the limit. An operation that fails is an error of
 * the engine, and it shows only the class of the failure, because the text of a failure can hold the plaintext. The
 * cancel of the node that asks is no such error.</li>
 * <li>A part of a request that got a secret gives the error {@code secret-in-request} to each reference to it, also for a
 * place without the secret and for a place that the part does not have. The error is no missing value: a {@code ?} does
 * not hide it, and {@code [*]} gives it when 1 round got a secret.</li>
 * <li>The other parts of the request, the other rounds and the response keep their values. A credential in a response has
 * no secret mark.</li>
 * </ul>
 */
class ExecutionDataSecretTest {

	private static final String TOKEN = "{#global.token}";

	private static final SecretInRequest SECRET_IN_REQUEST = new SecretInRequest();

	/** A run in which a path reads a body of 1 MB or less. */
	private static final PathLimits ONE_MB = new PathLimits(1, 5, 1000);

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	private final String plaintext = "Credential-" + UUID.randomUUID();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.token}", "{#global.token.$}", "{#global.token?}" })
	void answerGivesTheValueWithTheSecretMarkWhenTheReferenceReadsASecretGlobalVariable(String reference) {
		RunFixture run = runWithToken(() -> plaintext, reference, "{#global.limit}");

		assertAll(() -> assertEquals(new Value(plaintext, true), run.ask(reference)),
				() -> assertValue("50", run.ask("{#global.limit}")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "4711", "true", "null", "{\"id\": 4711}", "{password}", "{#global.limit}",
			" a \"b\" \\ \u00e9\n" })
	void answerGivesTheSameTextWhenThePlaintextLooksLikeAnotherValue(String text) {
		RunFixture run = runWithToken(() -> text, TOKEN);

		assertEquals(new Value(text, true), run.ask(TOKEN));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.token.$[*]}", "{#global.token.$.*}", "{#global.token.$..id}" })
	void answerGivesAnEmptyListWithTheSecretMarkWhenThePathHasAWildcard(String reference) {
		RunFixture run = runWithToken(() -> plaintext, reference);

		assertSecretValue("[]", run.ask(reference));
	}

	/** The plaintext is the text of a JSON object, but it is a text. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.token.$.id}", "{#global.token.$[0]}", "{#global.token.$.id?}",
			"{#global.token.$[?(@.id == 4711)]}" })
	void answerGivesNoPlaceWhenThePathFindsNoPlaceInThePlaintext(String reference) {
		RunFixture run = runWithToken(() -> "{\"id\": 4711}", reference);

		assertEquals(new Missing(MissingReason.NO_PLACE), run.ask(reference));
	}

	@Test
	void answerGivesNoVariableWhenTheNameOfTheSecretHasAnotherCase() {
		RunFixture run = runWithToken(() -> plaintext, TOKEN, "{#global.Token}");

		assertAll(() -> assertEquals(new Missing(MissingReason.NO_VARIABLE), run.ask("{#global.Token}")),
				() -> assertEquals(new Value(plaintext, true), run.ask(TOKEN)));
	}

	/** The node reads the secret in each round again. The number of a round names no place in a text. */
	@ParameterizedTest(name = "round {0}")
	@ValueSource(ints = { 0, 1 })
	void answerGivesTheSecretInEachRoundWhenTheReaderIsInALoop(int round) {
		String index = "{#global.token.$[{#loop_1.index}]}";
		RunFixture run = RunStartFixture.aStart(Map.of("createCI_1", List.of(TOKEN, index)))
			.withOrder(ORDER_WITH_LOOPS)
			.withSecretGlobalVariable("token", () -> plaintext)
			.run(THREADS)
			.loopStarts("loop_1", List.of(), "[1, 2]");

		assertAll(() -> assertEquals(new Value(plaintext, true), run.ask("createCI_1", List.of(round), TOKEN)),
				() -> assertEquals(new Missing(MissingReason.NO_PLACE), run.ask("createCI_1", List.of(round), index)));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.token}", "{#global.token.$.id}", "{#global.token?}" })
	void answerNamesTheLimitWhenThePlaintextIsAboveIt(String reference) {
		RunFixture run = RunStartFixture.aStart(reference, "{#global.limit}")
			.withLimits(ONE_MB)
			.withGlobalVariable("limit", 50)
			.withSecretGlobalVariable("token", () -> "x".repeat(MB + 1))
			.run(THREADS);

		assertAll(() -> assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE), run.ask(reference)),
				() -> assertValue("50", run.ask("{#global.limit}")));
	}

	/** The start gets the map of the fixture, and the second secret replaces the first one in that map. */
	@Test
	void answerGivesTheSecretOfTheStartWhenTheGlobalVariableChangesAfterTheStart() {
		RunStartFixture start = RunStartFixture.aStart(TOKEN).withSecretGlobalVariable("token", () -> plaintext);
		RunFixture run = start.run(THREADS);

		start.withSecretGlobalVariable("token", () -> "another plaintext");

		assertEquals(new Value(plaintext, true), run.ask(TOKEN));
	}

	/** The start of the run and the end of another node ask nothing. */
	@Test
	void answerKeepsNoPlaintextBetweenTwoQuestionsWhenTheNodeAsksTwoTimes() {
		AtomicInteger calls = new AtomicInteger();
		RunFixture run = runWithToken(counted(calls), TOKEN, "{#createCI_1.rs.body.$.id}").nodeEnds("createCI_1",
				json("{\"id\": 4711}"));
		int beforeTheFirstQuestion = calls.get();

		ValueAnswer first = run.ask(TOKEN);
		ValueAnswer second = run.ask(TOKEN);

		assertAll(() -> assertEquals(0, beforeTheFirstQuestion, "the calls before the first question"),
				() -> assertEquals(new Value(plaintext, true), first),
				() -> assertEquals(new Value(plaintext, true), second),
				() -> assertEquals(2, calls.get(), "the calls after 2 questions"));
	}

	/** For a path with the number of a round, the run keeps the full value of a variable that is not secret. */
	@Test
	void keptValuesHasNoPlaintextWhenANodeGotTheSecret() {
		String index = "{#global.token.$[{#loop_1.index}]}";
		RunFixture run = RunStartFixture
			.aStart(Map.of("createCI_1", List.of(TOKEN, index), "reader_1", List.of(TOKEN, "{#global.limit}")))
			.withOrder(ORDER_WITH_LOOPS)
			.withGlobalVariable("limit", 50)
			.withSecretGlobalVariable("token", () -> plaintext)
			.run(THREADS);
		Set<String> atTheStart = run.data().keptValues();
		run.loopStarts("loop_1", List.of(), "[1]");

		ValueAnswer answer = run.ask("createCI_1", List.of(0), TOKEN);
		run.ask("createCI_1", List.of(0), index);

		assertAll(() -> assertEquals(new Value(plaintext, true), answer),
				() -> assertEquals(Set.of("50"), atTheStart),
				() -> assertEquals(Set.of("50", "1"), run.data().keptValues()));
	}

	/**
	 * The JSON library keeps its buffers for each thread and does not clear them. A thread of the evaluations lives as long
	 * as the application, so a plaintext that goes through such a buffer would stay in the memory after the answer. The
	 * variable that is not secret goes through them first. So the test shows that it reads the correct buffers, and it does
	 * not overwrite a plaintext in them.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.token}", "{#global.token.$[*]}", "{#global.token.$.id}" })
	void answerLeavesNoPlaintextInTheBuffersOfTheThreadsWhenTheNodeReadsTheSecret(String reference) throws Exception {
		String notSecret = "Public-" + UUID.randomUUID();
		ExecutorService executor = Executors.newSingleThreadExecutor();
		try (EvaluationThreads threads = new EvaluationThreads(executor, () -> 0L)) {
			RunFixture run = RunStartFixture.aStart("{#global.name}", reference)
				.withGlobalVariable("name", notSecret)
				.withSecretGlobalVariable("token", () -> plaintext)
				.run(threads);
			run.ask("{#global.name}");

			run.ask(reference);

			String ofTheEvaluation = executor.submit(ExecutionDataSecretTest::jsonBuffersOfThisThread).get();
			String ofTheNode = jsonBuffersOfThisThread();
			assertAll(() -> assertTrue(ofTheEvaluation.contains(notSecret), "the other text on the evaluation thread"),
					() -> assertTrue(ofTheNode.contains(notSecret), "the other text on the thread of the node"),
					() -> assertFalse(ofTheEvaluation.contains(plaintext), "the plaintext on the evaluation thread"),
					() -> assertFalse(ofTheNode.contains(plaintext), "the plaintext on the thread of the node"));
		}
	}

	/** @return the content of each text buffer that the JSON library keeps for the next use on this thread */
	private static String jsonBuffersOfThisThread() {
		BufferRecycler buffers = JsonRecyclerPools.defaultPool().acquireAndLinkPooled();
		StringBuilder content = new StringBuilder();
		for (int kind : List.of(BufferRecycler.CHAR_TOKEN_BUFFER, BufferRecycler.CHAR_CONCAT_BUFFER,
				BufferRecycler.CHAR_TEXT_BUFFER, BufferRecycler.CHAR_NAME_COPY_BUFFER)) {
			char[] buffer = buffers.allocCharBuffer(kind);
			content.append(buffer).append('\n');
			buffers.releaseCharBuffer(kind, buffer);
		}
		buffers.releaseToPool();
		return content.toString();
	}

	@Test
	void answerThrowsIllegalStateExceptionWhenTheReadsOfTheNodeHaveEnded() {
		AtomicInteger calls = new AtomicInteger();
		RunFixture run = runWithToken(counted(calls), TOKEN);
		assertEquals(new Value(plaintext, true), run.ask(TOKEN));

		run.readsEnd("reader_1");

		assertThrowsExactly(IllegalStateException.class, () -> run.ask(TOKEN));
		assertEquals(1, calls.get(), "the calls after the end of the reads");
	}

	@Test
	void answerThrowsIllegalStateExceptionWhenTheStartDidNotNameTheSecretForTheNode() {
		AtomicInteger calls = new AtomicInteger();
		RunFixture run = RunStartFixture.aStart(Map.of("reader_2", List.of(TOKEN)))
			.withSecretGlobalVariable("token", counted(calls))
			.run(THREADS);
		assertEquals(new Value(plaintext, true), run.ask("reader_2", TOKEN));

		assertThrowsExactly(IllegalStateException.class, () -> run.ask("reader_1", TOKEN));
		assertEquals(1, calls.get(), "the calls after the question of the other node");
	}

	/** The run starts, and the other references have their values. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("failuresWithTheText")
	void answerThrowsIllegalStateExceptionWithoutTheTextOfTheFailureWhenTheOperationFails(String description,
			Function<String, RuntimeException> failureWith) {
		RunFixture run = runWithToken(() -> {
			throw failureWith.apply(plaintext);
		}, TOKEN, "{#global.limit}");

		IllegalStateException failure = assertThrowsExactly(IllegalStateException.class, () -> run.ask(TOKEN));

		assertAll(() -> assertFalse(stackTraceOf(failure).contains(plaintext), "the plaintext in the exception"),
				() -> assertNull(failure.getCause(), "the cause"),
				() -> assertValue("50", run.ask("{#global.limit}")));
	}

	static Stream<Arguments> failuresWithTheText() {
		return Stream.of(failure("an exception of another type", IllegalArgumentException::new),
				failure("an exception of the same type", IllegalStateException::new),
				failure("an exception with a cause",
						text -> new IllegalStateException("The decryption failed.", new IllegalArgumentException(text))));
	}

	private static Arguments failure(String description, Function<String, RuntimeException> failureWith) {
		return arguments(description, failureWith);
	}

	/** A value {@code null} would be a wrong answer, because the plaintext of a secret is always a text. */
	@Test
	void answerThrowsIllegalStateExceptionWhenTheOperationGivesNoText() {
		RunFixture run = runWithToken(() -> null, TOKEN);

		IllegalStateException failure = assertThrowsExactly(IllegalStateException.class, () -> run.ask(TOKEN));

		assertNull(failure.getCause(), "the cause");
	}

	/** So an operator can tell a secret that the engine cannot decrypt from an operation that gives nothing. */
	@Test
	void answerNamesTheClassOfTheFailureOnlyWhenTheOperationFails() {
		RunFixture failed = runWithToken(() -> {
			throw new IllegalArgumentException(plaintext);
		}, TOKEN);
		RunFixture withoutText = runWithToken(() -> null, TOKEN);

		String ofTheFailure = assertThrowsExactly(IllegalStateException.class, () -> failed.ask(TOKEN)).getMessage();
		String ofNoText = assertThrowsExactly(IllegalStateException.class, () -> withoutText.ask(TOKEN)).getMessage();

		assertAll(() -> assertTrue(ofTheFailure.contains(IllegalArgumentException.class.getName()), ofTheFailure),
				() -> assertFalse(ofNoText.contains("Exception"), ofNoText));
	}

	/** Without this error, 1 of the 2 maps would decide if the value has the secret mark. */
	@Test
	void startThrowsIllegalArgumentExceptionWhenAGlobalVariableIsSecretAndNotSecret() {
		RunStartFixture start = RunStartFixture.aStart(TOKEN)
			.withGlobalVariable("token", plaintext)
			.withSecretGlobalVariable("token", () -> plaintext);

		IllegalArgumentException failure = assertThrowsExactly(IllegalArgumentException.class, start::build);

		assertFalse(stackTraceOf(failure).contains(plaintext), "the plaintext in the exception");
	}

	/**
	 * The evaluation of the path waits until the cancelled node stops it, so the node always waits for its answer. An
	 * exception of the class {@link IllegalStateException} itself would be an error of the engine.
	 */
	@Test
	@Timeout(30)
	void answerThrowsCancellationExceptionWhenTheNodeIsCancelled() {
		String reference = "{#global.token.$.id}";
		try (EvaluationThreads threads = new EvaluationThreads(Executors.newSingleThreadExecutor(), () -> {
			waitForAnInterrupt();
			return 0L;
		})) {
			RunFixture run = RunStartFixture.aStart(reference)
				.withSecretGlobalVariable("token", () -> plaintext)
				.run(threads);
			CancellationException cancelled;

			Thread.currentThread().interrupt();
			try {
				cancelled = assertThrowsExactly(CancellationException.class, () -> run.ask(reference));
			}
			finally {
				// This also clears the flag, because the next test uses this thread.
				assertTrue(Thread.interrupted(), "the interrupt flag of the thread");
			}

			assertFalse(stackTraceOf(cancelled).contains(plaintext), "the plaintext in the exception");
		}
	}

	private static void waitForAnInterrupt() {
		try {
			new CountDownLatch(1).await();
		}
		catch (InterruptedException stopped) {
			Thread.currentThread().interrupt();
		}
	}

	/** The secret is in 1 place of the part, for example in the header {@code Authorization}. */
	@ParameterizedTest(name = "rq.{0}.{1}")
	@CsvSource(delimiter = '|',
			value = { "header | $", "header | $.Authorization", "header | $.authorization", "header | $.Accept",
					"header | $.unknown", "header | $.*", "header | $.Authorization?", "path | $.id", "path | $",
					"query | $.state", "query | $", "body | $", "body | $.id", "body | $.unknown",
					"body | $.ports[*].name", "body | $.id?" })
	void answerGivesSecretInRequestWhenThePartOfTheRequestGotTheSecret(String part, String path) {
		String reference = "{#login_1.rq." + part + "." + path + "}";
		RunFixture run = RunFixture.start(THREADS, DEFAULT_LIMITS, reference)
			.nodeEnds("login_1", requestWithSecretIn(part, "{}"), withoutBody());

		assertEquals(SECRET_IN_REQUEST, run.ask(reference));
	}

	/** The external system shows the credential of the header in its response. */
	@Test
	void answerGivesTheOtherPartsAndTheResponseWhenOnlyTheHeaderGotTheSecret() {
		String header = "{#login_1.rq.header.$.Authorization}";
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS, header, "{#login_1.rq.path.$.group}", "{#login_1.rq.query.$.state}",
					"{#login_1.rq.body.$.id}", "{#login_1.rs.status}", "{#login_1.rs.body.$.token}")
			.nodeEnds("login_1", requestWithSecretIn("header", """
					{"path": {"group": "network"}, "query": {"state": "new"}, "body": {"id": 4711}}"""),
					json("{\"token\": \"" + plaintext + "\"}"));

		assertAll(() -> assertEquals(SECRET_IN_REQUEST, run.ask(header)),
				() -> assertValue("\"network\"", run.ask("{#login_1.rq.path.$.group}")),
				() -> assertValue("\"new\"", run.ask("{#login_1.rq.query.$.state}")),
				() -> assertValue("4711", run.ask("{#login_1.rq.body.$.id}")),
				() -> assertValue("200", run.ask("{#login_1.rs.status}")),
				() -> assertEquals(new Value(plaintext, false), run.ask("{#login_1.rs.body.$.token}")));
	}

	@Test
	void answerGivesSecretInRequestWhenTheNodeGotNoResponse() {
		String header = "{#login_1.rq.header.$.Authorization}";
		RunFixture run = RunFixture.start(THREADS, DEFAULT_LIMITS, header, "{#login_1.rs.status}")
			.nodeEndsWithoutResponse("login_1", requestWithSecretIn("header", "{}"));

		assertAll(() -> assertEquals(SECRET_IN_REQUEST, run.ask(header)),
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask("{#login_1.rs.status}")));
	}

	@Test
	void answerGivesSecretInRequestOnlyForTheSelectedRoundWhenARoundBeforeTheLastOneGotTheSecret() {
		RunFixture run = afterThreeRoundsWithASecretIn(1);

		assertAll(() -> assertValue("\"text/0\"", run.ask("{#createCI_1[0].rq.header.$.Accept}")),
				() -> assertEquals(SECRET_IN_REQUEST, run.ask("{#createCI_1[1].rq.header.$.Accept}")),
				() -> assertValue("\"text/2\"", run.ask("{#createCI_1[-1].rq.header.$.Accept}")),
				() -> assertEquals(SECRET_IN_REQUEST, run.ask("{#createCI_1[*].rq.header.$.Accept}")),
				() -> assertValue("[100,101,102]", run.ask("{#createCI_1[*].rq.body.$.id}")));
	}

	@Test
	void answerGivesSecretInRequestOnlyForTheSelectedRoundWhenTheLastRoundGotTheSecret() {
		RunFixture run = afterThreeRoundsWithASecretIn(2);

		assertAll(() -> assertValue("\"text/0\"", run.ask("{#createCI_1[0].rq.header.$.Accept}")),
				() -> assertValue("\"text/1\"", run.ask("{#createCI_1[1].rq.header.$.Accept}")),
				() -> assertEquals(SECRET_IN_REQUEST, run.ask("{#createCI_1[-1].rq.header.$.Accept}")),
				() -> assertEquals(SECRET_IN_REQUEST, run.ask("{#createCI_1[*].rq.header.$.Accept}")),
				() -> assertValue("[100,101,102]", run.ask("{#createCI_1[*].rq.body.$.id}")));
	}

	/** @return a run after a LOOP with 3 rounds, in which the header of 1 round got the secret */
	private static RunFixture afterThreeRoundsWithASecretIn(int secretRound) {
		RunFixture run = RunFixture.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_LOOPS, Map.of("reader_1",
				List.of("{#createCI_1[0].rq.header.$.Accept}", "{#createCI_1[1].rq.header.$.Accept}",
						"{#createCI_1[-1].rq.header.$.Accept}", "{#createCI_1[*].rq.header.$.Accept}",
						"{#createCI_1[*].rq.body.$.id}")))
			.loopStarts("loop_1", List.of(), "[1, 2, 3]");
		for (int round = 0; round < 3; round++) {
			run.nodeEnds("createCI_1", List.of(round), requestOfRound(round, round == secretRound), withoutBody())
				.roundEnds("loop_1", List.of(round));
		}
		return run.loopEnds("loop_1", List.of());
	}

	private static NodeRequest requestOfRound(int round, boolean secret) {
		String body = "\"body\": {\"id\": 10" + round + "}";
		return secret ? requestWithSecretIn("header", "{" + body + "}")
				: request("{\"header\": {\"Accept\": \"text/" + round + "\"}, " + body + "}");
	}

	@Test
	void answerGivesSecretInRequestOnlyInTheOwnRoundWhenTheReaderIsInTheLoop() {
		String accept = "{#createCI_1.rq.header.$.Accept}";
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_LOOPS, Map.of("closeCI_1", List.of(accept)))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), requestOfRound(0, false), withoutBody())
			.nodeEnds("createCI_1", List.of(1), requestOfRound(1, true), withoutBody());

		assertAll(() -> assertValue("\"text/0\"", run.ask("closeCI_1", List.of(0), accept)),
				() -> assertEquals(SECRET_IN_REQUEST, run.ask("closeCI_1", List.of(1), accept)));
	}

	/** For such a path, the run evaluates the path in the full part only when the node asks. */
	@ParameterizedTest(name = "rq.{0} in round {1}")
	@CsvSource({ "body, 0", "body, 1", "query, 1" })
	void answerGivesSecretInRequestWhenThePathHasTheNumberOfTheRound(String part, int round) {
		String reference = "{#getCIs_1.rq." + part + ".$.ids[{#loop_1.index}]}";
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_LOOPS, Map.of("createCI_1", List.of(reference)))
			.nodeEnds("getCIs_1", requestWithSecretIn(part, "{}"), withoutBody())
			.loopStarts("loop_1", List.of(), "[1, 2]");

		assertEquals(SECRET_IN_REQUEST, run.ask("createCI_1", List.of(round), reference));
	}

	/** The engine can give an operation whose own text shows the plaintext, as a record does. */
	@Test
	void toStringShowsNoPlaintextWhenTheRunHasASecret() {
		record Decrypted(String text) implements Supplier<String> {

			@Override
			public String get() {
				return text;
			}

		}
		RunStartFixture fixture = RunStartFixture.aStart(TOKEN)
			.withSecretGlobalVariable("token", new Decrypted(plaintext));
		RunStart start = fixture.build();
		KeptResult kept = new KeptResult.SecretVariable(new Decrypted(plaintext));
		RunFixture run = fixture.run(THREADS);

		ValueAnswer answer = run.ask(TOKEN);

		assertAll(() -> assertEquals(new Value(plaintext, true), answer),
				() -> assertFalse(answer.toString().contains(plaintext), "the plaintext in the text of the answer"),
				() -> assertFalse(start.toString().contains(plaintext), "the plaintext in the text of the start"),
				() -> assertFalse(kept.toString().contains(plaintext), "the plaintext in the text of the kept result"),
				() -> assertFalse(run.data().toString().contains(plaintext), "the plaintext in the text of the run"));
	}

	/** @return an operation that gives the plaintext and counts its calls */
	private Supplier<String> counted(AtomicInteger calls) {
		return () -> {
			calls.incrementAndGet();
			return plaintext;
		};
	}

	/** @return a run whose last node has the references, with the secret {@code token} and the variable {@code limit} */
	private static RunFixture runWithToken(Supplier<String> token, String... references) {
		return RunStartFixture.aStart(references)
			.withGlobalVariable("limit", 50)
			.withSecretGlobalVariable("token", token)
			.run(THREADS);
	}

	/** @return all that a log line with the exception shows, also of its causes and of each suppressed exception */
	private static String stackTraceOf(Throwable failure) {
		StringWriter text = new StringWriter();
		failure.printStackTrace(new PrintWriter(text, true));
		return text.toString();
	}

}
