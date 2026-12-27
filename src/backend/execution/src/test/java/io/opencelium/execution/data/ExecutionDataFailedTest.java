package io.opencelium.execution.data;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.ocel.ValueAnswer.SecretInRequest;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertValue;
import static io.opencelium.execution.testsupport.fixture.RequestFixture.request;
import static io.opencelium.execution.testsupport.fixture.RequestFixture.requestWithSecretIn;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static io.opencelium.execution.testsupport.fixture.RunFixture.DEFAULT_LIMITS;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_LOOPS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A later node reads what a failed node left:
 * <ul>
 * <li>{@code failed} is {@code true} after a failed request, with and without a response, and {@code false} after a correct
 * one. A node that did not execute has no value for it.</li>
 * <li>After a failure with a full response, for example with the status code 404, each part of the response has its value.
 * After a failure without such a response, for example a timeout, the parts are missing.</li>
 * <li>The parts of the request have their values after each failure, by the same rules as after a correct request.</li>
 * <li>In a LOOP, each round has its own value, and the round selectors work as for a part of the response.</li>
 * </ul>
 */
class ExecutionDataFailedTest {

	private static final String FAILED = "{#createCI_1.failed}";

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("endsOfTheNode")
	void answerTellsIfTheRequestFailedWhenTheNodeEnded(String end, Consumer<RunFixture> nodeEnds, String expected) {
		RunFixture run = RunFixture.start(THREADS, DEFAULT_LIMITS, FAILED);

		nodeEnds.accept(run);

		assertValue(expected, run.ask(FAILED));
	}

	static Stream<Arguments> endsOfTheNode() {
		return Stream.of(
				end("a correct request", run -> run.nodeEnds("createCI_1", json("{\"failed\": true}")), "false"),
				end("a failure with a response", run -> run.nodeFailsWithResponse("createCI_1", notFound("{}")), "true"),
				end("a failure with the status code 200",
						run -> run.nodeFailsWithResponse("createCI_1", json("{\"error\": \"Closed\"}")), "true"),
				end("a failure without a response", run -> run.nodeEndsWithoutResponse("createCI_1"), "true"));
	}

	private static Arguments end(String name, Consumer<RunFixture> nodeEnds, String expected) {
		return arguments(name, nodeEnds, expected);
	}

	/** The node is in the branch of an IF that does not execute, or it did not come to its turn. */
	@Test
	void answerGivesNotExecutedForFailedWhenTheNodeDidNotExecute() {
		String skipped = "{#skipped_1.failed}";
		RunFixture run = RunFixture.start(THREADS, DEFAULT_LIMITS, FAILED, skipped).readsEnd("skipped_1");

		assertAll(() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(skipped)),
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(FAILED)));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{#createCI_1.rs.status}                | 404
			{#createCI_1.rs.header.$.X-Request-Id} | "r-4711"
			{#createCI_1.rs.body.$.reason}         | "No group"
			{#createCI_1.rs.body}                  | {"reason":"No group"}
			{#createCI_1.rq.body.$.Title}          | "Router 7"
			{#createCI_1.rq.query.$.state}         | "new"
			""")
	void answerGivesTheValueWhenTheNodeFailedWithAResponse(String reference, String expected) {
		RunFixture run = RunFixture.start(THREADS, DEFAULT_LIMITS, reference)
			.nodeFailsWithResponse("createCI_1", List.of(),
					request("{\"query\": {\"state\": \"new\"}, \"body\": {\"Title\": \"Router 7\"}}"),
					notFound("{\"reason\": \"No group\"}"));

		assertValue(expected, run.ask(reference));
	}

	/** The engine sent the request, so a later node can still read it. */
	@Test
	void answerGivesTheRequestAndNoPartOfTheResponseWhenTheNodeFailedWithoutAResponse() {
		String status = "{#createCI_1.rs.status}";
		String id = "{#createCI_1.rs.body.$.id}";
		String title = "{#createCI_1.rq.body.$.Title}";
		RunFixture run = RunFixture.start(THREADS, DEFAULT_LIMITS, FAILED, status, id, title)
			.nodeEndsWithoutResponse("createCI_1", request("{\"body\": {\"Title\": \"Router 7\"}}"));

		assertAll(() -> assertValue("true", run.ask(FAILED)), () -> assertValue("\"Router 7\"", run.ask(title)),
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(status)),
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(id)));
	}

	@Test
	void answerTellsThatTheRequestFailedAndHidesThePartWithTheSecretWhenTheHeaderGotASecret() {
		String header = "{#createCI_1.rq.header.$.Authorization}";
		RunFixture run = RunFixture.start(THREADS, DEFAULT_LIMITS, FAILED, header)
			.nodeFailsWithResponse("createCI_1", List.of(),
					requestWithSecretIn("header",
							"{\"header\": {\"Authorization\": \"Credential-" + UUID.randomUUID() + "\"}}"),
					notFound("{}"));

		assertAll(() -> assertValue("true", run.ask(FAILED)),
				() -> assertEquals(new SecretInRequest(), run.ask(header)));
	}

	/** Round 0 is correct, round 1 fails with a response, round 2 fails without one, and round 3 does not execute the node. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{#createCI_1[*].failed}    | [false,true,true,null]
			{#createCI_1[0].failed}    | false
			{#createCI_1[1].failed}    | true
			{#createCI_1[2].failed}    | true
			{#createCI_1[*].rs.status} | [200,404,null,null]
			""")
	void answerGivesTheValuesOfTheSelectedRoundsWhenSomeRoundsFailed(String reference, String expected) {
		RunFixture run = runAfterTheLoop(reference);

		assertValue(expected, run.ask(reference));
	}

	@Test
	void answerGivesNotExecutedForFailedWhenTheNodeDidNotExecuteInTheSelectedRound() {
		String lastRound = "{#createCI_1[-1].failed}";
		RunFixture run = runAfterTheLoop(lastRound);

		assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(lastRound));
	}

	/** 2 rounds are open at the same time, and each one has another result. */
	@Test
	void answerGivesTheResultOfTheOwnRoundWhenTheReaderIsInTheSameLoop() {
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_LOOPS, Map.of("closeCI_1", List.of(FAILED)))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), json("{}"))
			.nodeFailsWithResponse("createCI_1", List.of(1), request("{}"), notFound("{}"));

		assertAll(() -> assertValue("false", run.ask("closeCI_1", List.of(0), FAILED)),
				() -> assertValue("true", run.ask("closeCI_1", List.of(1), FAILED)));
	}

	/** An error response can be large, and it can repeat a credential. */
	@Test
	void keptValuesHasNoPartOfTheRequestAndOfTheResponseWhenALaterNodeReadsOnlyIfTheRequestFailed() {
		String marker = "ocMarker" + UUID.randomUUID();
		RunFixture run = RunFixture.start(THREADS, DEFAULT_LIMITS, FAILED)
			.nodeFailsWithResponse("createCI_1", List.of(), request("{\"body\": {\"Title\": \"" + marker + "\"}}"),
					notFound("{\"reason\": \"" + marker + "\"}"));

		assertValue("true", run.ask(FAILED));
		assertFalse(run.data().keptValues().stream().anyMatch(value -> value.contains(marker)),
				"the run keeps a value that no node reads");
	}

	private static RunFixture runAfterTheLoop(String reference) {
		return RunFixture.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_LOOPS, Map.of("reader_1", List.of(reference)))
			.loopStarts("loop_1", List.of(), "[1, 2, 3, 4]")
			.nodeEnds("createCI_1", List.of(0), json("{}"))
			.nodeFailsWithResponse("createCI_1", List.of(1), request("{}"), notFound("{}"))
			.nodeEndsWithoutResponse("createCI_1", List.of(2))
			.readsEnd("createCI_1", List.of(3))
			.roundEnds("loop_1", List.of(0))
			.roundEnds("loop_1", List.of(1))
			.roundEnds("loop_1", List.of(2))
			.roundEnds("loop_1", List.of(3))
			.loopEnds("loop_1", List.of());
	}

	private static ReceivedResponse notFound(String body) {
		return new ReceivedResponse(404,
				Map.of("Content-Type", List.of("application/json"), "X-Request-Id", List.of("r-4711")), body);
	}

}
