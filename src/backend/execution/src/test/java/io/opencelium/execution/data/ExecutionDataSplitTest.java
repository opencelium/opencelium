package io.opencelium.execution.data;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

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

/// A later node selects a request of a divided list as it selects a round of a LOOP. The request selector comes after the
/// round selectors. The tests use the order [RunFixture#ORDER_WITH_LOOPS]: `getCIs_1` is in no LOOP, `createCI_1` is in
/// `loop_1`, and `createPort_1` is in `loop_2` in `loop_1`.
class ExecutionDataSplitTest {

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{#getCIs_1[*].rs.body.$.id}           | [101,102,103]
			{#getCIs_1[0].rs.body.$.id}           | 101
			{#getCIs_1[1].rs.body.$.id}           | 102
			{#getCIs_1[-1].rs.body.$.id}          | 103
			{#getCIs_1[*].rs.body.$.price}        | [1.10,"1.10",12345678901234567890123]
			{#getCIs_1[*].rs.body.$.ports[*]}     | [["eth0","eth1"],[],["eth2"]]
			{#getCIs_1[*].rs.status}              | [201,200,202]
			{#getCIs_1[0].rs.status}              | 201
			{#getCIs_1[-1].rs.status}             | 202
			{#getCIs_1[*].rs.header.$.Location}   | ["/ci/101","/ci/102","/ci/103"]
			{#getCIs_1[*].rq.body.$.tickets}      | [[1,2],[3,4],[5]]
			{#getCIs_1[1].rq.body.$.tickets}      | [3,4]
			{#getCIs_1[-1].rq.body.$.tickets[0]}  | 5
			{#getCIs_1[*].rq.query.$.state}       | ["new","new","new"]
			{#getCIs_1[*].failed}                 | [false,false,false]
			{#getCIs_1[-1].failed}                | false
			{#getCIs_1.failed}                    | false
			""")
	void answerGivesTheValuesOfTheSelectedRequestsInTheirOrderWhenTheNodeEnded(String reference, String expected) {
		RunFixture run = run(reference)
			.requestEnds("getCIs_1", List.of(), 0, tickets("[1, 2]"),
					created(201, "{\"id\": 101, \"price\": 1.10, \"ports\": [\"eth0\", \"eth1\"]}", "/ci/101"))
			.requestEnds("getCIs_1", List.of(), 1, tickets("[3, 4]"),
					created(200, "{\"id\": 102, \"price\": \"1.10\", \"ports\": []}", "/ci/102"))
			.requestEnds("getCIs_1", List.of(), 2, tickets("[5]"),
					created(202, "{\"id\": 103, \"price\": 12345678901234567890123, \"ports\": [\"eth2\"]}", "/ci/103"))
			.dividedNodeEnds("getCIs_1", List.of(), 3, false);

		assertValue(expected, run.ask(reference));
	}

	/// The engine sent the second request, so a later node can still read it.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{#getCIs_1[*].rs.body.$.id}      | [101,null,103]
			{#getCIs_1[*].rs.status}         | [200,null,200]
			{#getCIs_1[*].rq.body.$.tickets} | [[1,2],[3,4],[5]]
			{#getCIs_1[*].failed}            | [false,true,false]
			{#getCIs_1[1].failed}            | true
			{#getCIs_1.failed}               | true
			""")
	void answerGivesNullForTheResponseOfTheSecondRequestWhenItGotATimeout(String reference, String expected) {
		assertValue(expected, runWithATimeoutInTheSecondRequest(reference).ask(reference));
	}

	@Test
	void answerGivesNotExecutedForTheResponseWhenTheSelectedRequestGotATimeout() {
		String id = "{#getCIs_1[1].rs.body.$.id}";
		String status = "{#getCIs_1[1].rs.status}";
		RunFixture run = runWithATimeoutInTheSecondRequest(id, status);

		assertAll(() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(id)),
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(status)));
	}

	private static RunFixture runWithATimeoutInTheSecondRequest(String... references) {
		return run(references).requestEnds("getCIs_1", List.of(), 0, tickets("[1, 2]"), json("{\"id\": 101}"))
			.requestFails("getCIs_1", List.of(), 1, tickets("[3, 4]"), null)
			.requestEnds("getCIs_1", List.of(), 2, tickets("[5]"), json("{\"id\": 103}"))
			.dividedNodeEnds("getCIs_1", List.of(), 3, true);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{#getCIs_1[*].rs.status}        | [200,404,200]
			{#getCIs_1[1].rs.body.$.reason} | "No group"
			{#getCIs_1[*].rs.body.$.id}     | [101,null,103]
			{#getCIs_1[*].failed}           | [false,true,false]
			""")
	void answerGivesThePartsOfTheResponseWhenTheSecondRequestFailedWithAResponse(String reference, String expected) {
		RunFixture run = run(reference).requestEnds("getCIs_1", List.of(), 0, json("{\"id\": 101}"))
			.requestFails("getCIs_1", List.of(), 1, request("{}"), notFound("{\"reason\": \"No group\"}"))
			.requestEnds("getCIs_1", List.of(), 2, json("{\"id\": 103}"))
			.dividedNodeEnds("getCIs_1", List.of(), 3, true);

		assertValue(expected, run.ask(reference));
	}

	@Test
	void answerGivesNoValueForTheThirdRequestWhenItDidNotGoOutAfterAFailure() {
		String each = "{#getCIs_1[*].rs.body.$.id}";
		String last = "{#getCIs_1[-1].rs.body.$.id}";
		String lastFailed = "{#getCIs_1[-1].failed}";
		String third = "{#getCIs_1[2].rs.body.$.id}";
		RunFixture run = run(each, last, lastFailed, third)
			.requestEnds("getCIs_1", List.of(), 0, json("{\"id\": 101}"))
			.requestFails("getCIs_1", List.of(), 1, request("{}"), null)
			.dividedNodeEnds("getCIs_1", List.of(), 2, true);

		assertAll(() -> assertValue("[101,null]", run.ask(each)),
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(last)),
				() -> assertValue("true", run.ask(lastFailed)),
				() -> assertEquals(new Missing(MissingReason.NO_ROUND), run.ask(third)));
	}

	/// The engine does not send an element that is too large, so its request has no part.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{#getCIs_1[*].rs.body.$.id}      | [101,null,103]
			{#getCIs_1[*].rq.body.$.tickets} | [[1,2],null,[4]]
			{#getCIs_1[*].failed}            | [false,true,false]
			""")
	void answerGivesNullForTheSecondRequestWhenItsElementIsTooLarge(String reference, String expected) {
		RunFixture run = run(reference)
			.requestEnds("getCIs_1", List.of(), 0, tickets("[1, 2]"), json("{\"id\": 101}"))
			.requestFails("getCIs_1", List.of(), 1, request("{}"), null)
			.requestEnds("getCIs_1", List.of(), 2, tickets("[4]"), json("{\"id\": 103}"))
			.dividedNodeEnds("getCIs_1", List.of(), 3, true);

		assertValue(expected, run.ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[3]", "[7]", "[2147483647]", "[-2]" })
	void answerGivesNoRoundWhenTheNodeHasThreeRequestsAndNotTheSelectedOne(String selector) {
		String id = "{#getCIs_1" + selector + ".rs.body.$.id}";
		String failed = "{#getCIs_1" + selector + ".failed}";
		RunFixture run = run(id, failed).requestEnds("getCIs_1", List.of(), 0, json("{\"id\": 101}"))
			.requestEnds("getCIs_1", List.of(), 1, json("{\"id\": 102}"))
			.requestEnds("getCIs_1", List.of(), 2, json("{\"id\": 103}"))
			.dividedNodeEnds("getCIs_1", List.of(), 3, false);

		assertAll(() -> assertEquals(new Missing(MissingReason.NO_ROUND), run.ask(id)),
				() -> assertEquals(new Missing(MissingReason.NO_ROUND), run.ask(failed)));
	}

	@Test
	void answerGivesAnEmptyListAndFalseWhenAnEmptyListHasNoRequest() {
		String each = "{#getCIs_1[*].rs.body.$.id}";
		String eachFailed = "{#getCIs_1[*].failed}";
		String failed = "{#getCIs_1.failed}";
		String first = "{#getCIs_1[0].rs.body.$.id}";
		String last = "{#getCIs_1[-1].rs.status}";
		RunFixture run = run(each, eachFailed, failed, first, last).dividedNodeEnds("getCIs_1", List.of(), 0, false);

		assertAll(() -> assertValue("[]", run.ask(each)), () -> assertValue("[]", run.ask(eachFailed)),
				() -> assertValue("false", run.ask(failed)),
				() -> assertEquals(new Missing(MissingReason.NO_ROUND), run.ask(first)),
				() -> assertEquals(new Missing(MissingReason.NO_ROUND), run.ask(last)));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[*].rs.body.$.id", "[0].rs.status", "[-1].rq.body", "[*].failed" })
	void answerGivesNotExecutedWhenTheDividedNodeDidNotExecute(String selectorAndPart) {
		String reference = "{#getCIs_1" + selectorAndPart + "}";
		RunFixture run = run(reference).readsEnd("getCIs_1");

		assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			[*][*].rs.body.$.id | [[101,102,103],[],null,[401,null]]
			[*][0].rs.body.$.id | [101,null,null,401]
			[*][-1].rs.body.$.id | [103,null,null,null]
			[0][*].rs.body.$.id | [101,102,103]
			[1][*].rs.body.$.id | []
			[-1][*].rs.body.$.id | [401,null]
			[0][-1].rs.body.$.id | 103
			[-1][0].rs.body.$.id | 401
			[*][*].failed       | [[false,false,false],[],null,[false,true]]
			[*][-1].failed      | [false,null,null,true]
			[3][1].failed       | true
			[*].failed          | [false,false,null,true]
			[3].failed          | true
			""")
	void answerGivesTheValuesOfTheRoundAndOfTheRequestWhenTheDividedNodeIsInALoop(String selectorsAndPart,
			String expected) {
		String reference = "{#createCI_1" + selectorsAndPart + "}";

		assertValue(expected, runAfterTheLoop(reference).ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			[4][*] | NO_ROUND
			[0][3] | NO_ROUND
			[1][0] | NO_ROUND
			[1][-1] | NO_ROUND
			[3][2] | NO_ROUND
			[2][*] | NOT_EXECUTED
			[2][0] | NOT_EXECUTED
			[3][1] | NOT_EXECUTED
			""")
	void answerGivesTheReasonOfTheRoundOrOfTheRequestWhenADividedNodeInALoopHasNoValue(String selectors,
			MissingReason reason) {
		String reference = "{#createCI_1" + selectors + ".rs.body.$.id}";

		assertEquals(new Missing(reason), runAfterTheLoop(reference).ask(reference));
	}

	private static RunFixture runAfterTheLoop(String reference) {
		return run(reference).loopStarts("loop_1", List.of(), "[1, 2, 3, 4]")
			.requestEnds("createCI_1", List.of(0), 0, json("{\"id\": 101}"))
			.requestEnds("createCI_1", List.of(0), 1, json("{\"id\": 102}"))
			.requestEnds("createCI_1", List.of(0), 2, json("{\"id\": 103}"))
			.dividedNodeEnds("createCI_1", List.of(0), 3, false)
			.dividedNodeEnds("createCI_1", List.of(1), 0, false)
			.readsEnd("createCI_1", List.of(2))
			.requestEnds("createCI_1", List.of(3), 0, json("{\"id\": 401}"))
			.requestFails("createCI_1", List.of(3), 1, request("{}"), null)
			.dividedNodeEnds("createCI_1", List.of(3), 2, true)
			.roundEnds("loop_1", List.of(0))
			.roundEnds("loop_1", List.of(1))
			.roundEnds("loop_1", List.of(2))
			.roundEnds("loop_1", List.of(3))
			.loopEnds("loop_1", List.of());
	}

	/// The requests of 2 rounds end in turn, as in 2 parallel rounds.
	@Test
	void answerGivesTheRequestsOfTheOwnRoundWhenTheReaderIsInTheSameLoop() {
		String each = "{#createCI_1[*].rs.body.$.id}";
		String last = "{#createCI_1[-1].rs.body.$.id}";
		String failed = "{#createCI_1.failed}";
		RunFixture run = start(Map.of("closeCI_1", List.of(each, last, failed)))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.requestEnds("createCI_1", List.of(0), 0, json("{\"id\": 101}"))
			.requestEnds("createCI_1", List.of(1), 0, json("{\"id\": 201}"))
			.requestFails("createCI_1", List.of(1), 1, request("{}"), notFound("{\"id\": 202}"))
			.requestEnds("createCI_1", List.of(0), 1, json("{\"id\": 102}"))
			.requestEnds("createCI_1", List.of(0), 2, json("{\"id\": 103}"))
			.dividedNodeEnds("createCI_1", List.of(1), 2, true)
			.dividedNodeEnds("createCI_1", List.of(0), 3, false);

		assertAll(() -> assertValue("[101,102,103]", run.ask("closeCI_1", List.of(0), each)),
				() -> assertValue("103", run.ask("closeCI_1", List.of(0), last)),
				() -> assertValue("false", run.ask("closeCI_1", List.of(0), failed)),
				() -> assertValue("[201,202]", run.ask("closeCI_1", List.of(1), each)),
				() -> assertValue("202", run.ask("closeCI_1", List.of(1), last)),
				() -> assertValue("true", run.ask("closeCI_1", List.of(1), failed)));
	}

	/// In the LOOP, `[*]` selects each request of the own round. After the LOOP, it selects each round.
	@Test
	void answerGivesEachReaderItsOwnListWhenTheTextOfTheReferenceIsEqualInTheLoopAndAfterIt() {
		String failed = "{#createCI_1[*].failed}";
		RunFixture run = start(Map.of("closeCI_1", List.of(failed), "reader_1", List.of(failed)))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.requestEnds("createCI_1", List.of(0), 0, json("{}"))
			.requestFails("createCI_1", List.of(0), 1, request("{}"), null)
			.requestEnds("createCI_1", List.of(0), 2, json("{}"))
			.dividedNodeEnds("createCI_1", List.of(0), 3, true)
			.requestEnds("createCI_1", List.of(1), 0, json("{}"))
			.dividedNodeEnds("createCI_1", List.of(1), 1, false);

		assertAll(() -> assertValue("[false,true,false]", run.ask("closeCI_1", List.of(0), failed)),
				() -> assertValue("[false]", run.ask("closeCI_1", List.of(1), failed)));

		run.readsEnd("closeCI_1", List.of(0))
			.readsEnd("closeCI_1", List.of(1))
			.roundEnds("loop_1", List.of(0))
			.roundEnds("loop_1", List.of(1))
			.loopEnds("loop_1", List.of());

		assertValue("[true,false]", run.ask(failed));
	}

	@Test
	void answerGives1ListForEachLoopAndTheRequestsWhenTheDividedNodeIsInALoopInALoop() {
		String fromTheOuterLoop = "{#createPort_1[*][*].rs.body.$.id}";
		String afterTheLoops = "{#createPort_1[*][*][*].rs.body.$.id}";
		RunFixture run = start(
				Map.of("closeCI_1", List.of(fromTheOuterLoop), "reader_1", List.of(afterTheLoops)))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.loopStarts("loop_2", List.of(0), "[1, 2]")
			.requestEnds("createPort_1", List.of(0, 0), 0, json("{\"id\": 1}"))
			.requestEnds("createPort_1", List.of(0, 0), 1, json("{\"id\": 2}"))
			.dividedNodeEnds("createPort_1", List.of(0, 0), 2, false)
			.requestEnds("createPort_1", List.of(0, 1), 0, json("{\"id\": 3}"))
			.dividedNodeEnds("createPort_1", List.of(0, 1), 1, false)
			.roundEnds("loop_2", List.of(0, 0))
			.roundEnds("loop_2", List.of(0, 1))
			.loopEnds("loop_2", List.of(0))
			.loopStarts("loop_2", List.of(1), "[1]")
			.requestEnds("createPort_1", List.of(1, 0), 0, json("{\"id\": 4}"))
			.dividedNodeEnds("createPort_1", List.of(1, 0), 1, false)
			.roundEnds("loop_2", List.of(1, 0))
			.loopEnds("loop_2", List.of(1));

		assertAll(() -> assertValue("[[1,2],[3]]", run.ask("closeCI_1", List.of(0), fromTheOuterLoop)),
				() -> assertValue("[[4]]", run.ask("closeCI_1", List.of(1), fromTheOuterLoop)));

		run.readsEnd("closeCI_1", List.of(0))
			.readsEnd("closeCI_1", List.of(1))
			.roundEnds("loop_1", List.of(0))
			.roundEnds("loop_1", List.of(1))
			.loopEnds("loop_1", List.of());

		assertValue("[[[1,2],[3]],[[4]]]", run.ask(afterTheLoops));
	}

	@Test
	void answerGivesTheRequestWithTheNumberOfTheCurrentRoundWhenTheRequestSelectorIsAnIndex() {
		String id = "{#getCIs_1[{#loop_3.index}].rs.body.$.id}";
		String name = "{#getCIs_1[*].rs.body.$.names[{#loop_3.index}]}";
		RunFixture run = start(Map.of("report_1", List.of(id, name)))
			.requestEnds("getCIs_1", List.of(), 0, json("{\"id\": 101, \"names\": [\"a\", \"b\"]}"))
			.requestEnds("getCIs_1", List.of(), 1, json("{\"id\": 102, \"names\": [\"c\"]}"))
			.dividedNodeEnds("getCIs_1", List.of(), 2, false)
			.loopStarts("loop_3", List.of(), "[1, 2, 3]");

		assertAll(() -> assertValue("101", run.ask("report_1", List.of(0), id)),
				() -> assertValue("102", run.ask("report_1", List.of(1), id)),
				() -> assertEquals(new Missing(MissingReason.NO_ROUND), run.ask("report_1", List.of(2), id)),
				() -> assertValue("[\"a\",\"c\"]", run.ask("report_1", List.of(0), name)),
				() -> assertValue("[\"b\",null]", run.ask("report_1", List.of(1), name)));
	}

	@Test
	void answerHidesOnlyThePartWithTheSecretWhenTheHeaderOfEachRequestGotASecret() {
		String header = "{#getCIs_1[*].rq.header.$.Authorization}";
		String tickets = "{#getCIs_1[*].rq.body.$.tickets}";
		String credential = "Credential-" + UUID.randomUUID();
		RunFixture run = run(header, tickets)
			.requestEnds("getCIs_1", List.of(), 0, withASecretHeader(credential, "[1, 2]"), json("{}"))
			.requestEnds("getCIs_1", List.of(), 1, withASecretHeader(credential, "[3]"), json("{}"))
			.dividedNodeEnds("getCIs_1", List.of(), 2, false);

		assertAll(() -> assertEquals(new SecretInRequest(), run.ask(header)),
				() -> assertValue("[[1,2],[3]]", run.ask(tickets)));
	}

	private static NodeRequest withASecretHeader(String credential, String tickets) {
		return requestWithSecretIn("header", "{\"header\": {\"Authorization\": \"" + credential
				+ "\"}, \"body\": {\"tickets\": " + tickets + "}}");
	}

	private static NodeRequest tickets(String part) {
		return request("{\"query\": {\"state\": \"new\"}, \"body\": {\"source\": \"nightly\", \"tickets\": " + part + "}}");
	}

	private static ReceivedResponse created(int statusCode, String body, String location) {
		return new ReceivedResponse(statusCode,
				Map.of("Content-Type", List.of("application/json"), "Location", List.of(location)), body);
	}

	private static ReceivedResponse notFound(String body) {
		return new ReceivedResponse(404, Map.of("Content-Type", List.of("application/json")), body);
	}

	private static RunFixture run(String... references) {
		return start(Map.of("reader_1", List.of(references)));
	}

	private static RunFixture start(Map<String, List<String>> references) {
		return RunFixture.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_LOOPS, references);
	}

}
