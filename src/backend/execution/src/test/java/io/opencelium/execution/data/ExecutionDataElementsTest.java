package io.opencelium.execution.data;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.ocel.ElementViews;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.ocel.ValueAnswer.SecretInRequest;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.ocel.ValueQuestion.ItemValue;
import io.opencelium.execution.ocel.ValueQuestion.ReferenceValue;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;
import io.opencelium.execution.testsupport.fixture.RunStartFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertValue;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.threadsWithoutMemoryForElements;
import static io.opencelium.execution.testsupport.fixture.RequestFixture.request;
import static io.opencelium.execution.testsupport.fixture.RequestFixture.requestWithSecretIn;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_LOOPS;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_SCRIPTS;
import static io.opencelium.execution.testsupport.fixture.RunStartFixture.aStart;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class ExecutionDataElementsTest {

	private static final String TICKETS = """
			{ "team": "blue", "main": "b", "result": [
			  { "id": 1, "title": "Router", "state": "open", "team": "blue", "note": "ocUnread",
			    "tags": [ { "id": "a" }, { "id": "b" } ], "names": [ "r0", "r1" ] },
			  { "id": 2, "state": "new", "team": "red", "note": "ocUnread", "tags": [], "names": [ "s0" ] },
			  { "id": 3, "title": "Printer", "state": "open", "team": "blue", "note": "ocUnread" } ] }""";

	private static final String ID = "{#getCIs_1.rs.body.$.result[*].id}";

	private static final String TITLE = "{#getCIs_1.rs.body.$.result[*].title}";

	private static final String CREATED = "{#createCI_1[*].rs.body.$.id}";

	private static final String CREATED_FAILED = "{#createCI_1[*].failed}";

	private static final String CLOSED = "{#closeCI_1[*].rs.body.$.id}";

	private static final String CLOSED_FAILED = "{#closeCI_1[*].failed}";

	private static final String PORT = "{#createPort_1[*][*].rs.body.$.id}";

	private static final String PORT_FAILED = "{#createPort_1[*][*].failed}";

	private static final String SENT = "{#getCIs_1[*].rs.body.$.id}";

	private static final String SENT_FAILED = "{#getCIs_1[*].failed}";

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	/// With the list of the found values, the title of ticket 3 would move to ticket 2.
	@Test
	void elementsOfKeepsEachValueAtItsElementWhenTheSecondElementHasNoTitle() {
		RunFixture run = run(ID, TITLE).nodeEnds("getCIs_1", json(TICKETS));

		assertAll(() -> assertEquals(List.of("1", "2", "3"), inEachElement(run, ID)),
				() -> assertEquals(List.of("\"Router\"", "NO_PLACE", "\"Printer\""), inEachElement(run, TITLE)));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			$.result[?(@.state == 'open')].id      | 1, 3
			$.result[?(@.team == $.team)].title    | "Router", "Printer"
			$.result[?(@.state == 'new')].title    | NO_PLACE
			$.result[0:2].id                       | 1, 2
			$.result[-2:].title                    | NO_PLACE, "Printer"
			$.result[*].tags[*].id                 | ["a","b"], [], []
			$.result[*].tags[?(@.id == $.main)].id | ["b"], [], []
			$.result[*].tags[0].id                 | "a", NO_PLACE, NO_PLACE
			$.result[?(@.state == 'closed')].id    | ``
			$.unknown[*].id                        | ``
			""")
	void elementsOfGives1ElementForEachSelectedElementWhenThePathHasASelector(String path, String expected) {
		String reference = "{#getCIs_1.rs.body." + path + "}";
		RunFixture run = run(reference).nodeEnds("getCIs_1", json(TICKETS));

		assertEquals(expected, String.join(", ", inEachElement(run, reference)));
	}

	@Test
	void viewOfGivesTheFullListWhenAFieldOutsideTheElementFormHasTheSameReference() {
		RunFixture run = aStart(TITLE).withOrder(ORDER_WITH_LOOPS)
			.withElementReferences("reader_1", TITLE)
			.run(THREADS)
			.nodeEnds("getCIs_1", json(TICKETS));

		assertAll(() -> assertValue("[\"Router\",\"Printer\"]", run.ask(TITLE)),
				() -> assertEquals(List.of("\"Router\"", "NO_PLACE", "\"Printer\""), inEachElement(run, TITLE)));
	}

	@Test
	void elementsOfGivesTheSameValueInEachElementWhenAReferenceHasNoSourceList() {
		String status = "{#getCIs_1.rs.status}";
		String team = "{#getCIs_1.rs.body.$.team}";
		String limit = "{#global.limit}";
		String unknown = "{#getCIs_1.rs.body.$.unknown}";
		RunFixture run = aStart().withOrder(ORDER_WITH_LOOPS)
			.withElementReferences("reader_1", ID, status, team, limit, unknown)
			.withGlobalVariable("limit", 50)
			.withPublicValues("reader_1", Map.of("url", "https://tickets.example.com"))
			.run(THREADS)
			.nodeEnds("getCIs_1", json(TICKETS));

		assertAll(() -> assertEquals(List.of("200", "200", "200"), inEachElement(run, status)),
				() -> assertEquals(List.of("\"blue\"", "\"blue\"", "\"blue\""), inEachElement(run, team)),
				() -> assertEquals(List.of("50", "50", "50"), inEachElement(run, limit)),
				() -> assertEquals(List.of("NO_PLACE", "NO_PLACE", "NO_PLACE"), inEachElement(run, unknown)));
		elementsOf(run)
			.forEach(view -> assertValue("\"https://tickets.example.com\"", view.answer(new ItemValue("url"))));
	}

	@Test
	void elementsOfReadsTheElementOfTheOwnRoundWhenTheReaderIsInALoop() {
		String tag = "{#loop_1.item.$.tags[*].id}";
		String ticket = "{#loop_1.item.$.id}";
		String number = "{#loop_1.index}";
		RunFixture run = start("closeCI_1", tag, ticket, number).loopStarts("loop_1", List.of(), """
				[ { "id": 1, "tags": [ { "id": "a" } ] }, { "id": 2, "tags": [ { "id": "b" }, { "id": "c" } ] } ]""");

		assertAll(() -> assertEquals(List.of("\"a\""), inEachElement(run, "closeCI_1", List.of(0), tag)),
				() -> assertEquals(List.of("\"b\"", "\"c\""), inEachElement(run, "closeCI_1", List.of(1), tag)),
				() -> assertEquals(List.of("2", "2"), inEachElement(run, "closeCI_1", List.of(1), ticket)),
				() -> assertEquals(List.of("1", "1"), inEachElement(run, "closeCI_1", List.of(1), number)));
	}

	@Test
	void elementsOfUsesTheNumberOfTheOwnRoundWhenThePathHasOne() {
		String row = "{#getCIs_1.rs.body.$.pages[{#loop_3.index}].rows[*].id}";
		RunFixture rows = start("report_1", row)
			.nodeEnds("getCIs_1", json("{ \"pages\": [ { \"rows\": [ { \"id\": 1 } ] }, "
					+ "{ \"rows\": [ { \"id\": 2 }, { \"id\": 3 } ] } ] }"))
			.loopStarts("loop_3", List.of(), "[1, 2]");
		String name = "{#getCIs_1.rs.body.$.result[*].names[{#loop_3.index}]}";
		RunFixture names = start("report_1", name).nodeEnds("getCIs_1", json(TICKETS))
			.loopStarts("loop_3", List.of(), "[1, 2]");

		assertAll(() -> assertEquals(List.of("1"), inEachElement(rows, "report_1", List.of(0), row)),
				() -> assertEquals(List.of("2", "3"), inEachElement(rows, "report_1", List.of(1), row)),
				() -> assertEquals(List.of("\"r0\"", "\"s0\"", "NO_PLACE"),
						inEachElement(names, "report_1", List.of(0), name)),
				() -> assertEquals(List.of("\"r1\"", "NO_PLACE", "NO_PLACE"),
						inEachElement(names, "report_1", List.of(1), name)));
	}

	@Test
	void elementsOfGivesTheElementsOfTheStartDataAndOfAGlobalVariableWhenTheyHoldTheSourceList() {
		String ticket = "{#webhook.body.$.tickets[*].id}";
		String team = "{#global.teams.$[*].name}";
		RunFixture fromTheStart = aStart().withElementReferences("reader_1", ticket)
			.withWebhook(new WebhookRequest(Map.of(), Map.of("Content-Type", List.of("application/json")),
					"{ \"tickets\": [ { \"id\": 7 }, {}, { \"id\": 9 } ] }"))
			.run(THREADS);
		RunFixture fromAVariable = aStart().withElementReferences("reader_1", team)
			.withGlobalVariable("teams", List.of(Map.of("name", "blue"), Map.of(), Map.of("name", "red")))
			.run(THREADS);

		assertAll(() -> assertEquals(List.of("7", "NO_PLACE", "9"), inEachElement(fromTheStart, ticket)),
				() -> assertEquals(List.of("\"blue\"", "NO_PLACE", "\"red\""), inEachElement(fromAVariable, team)));
	}

	@Test
	void elementsOfGives1ElementForEachRoundWhenTheRoundsAreTheSourceList() {
		String ports = "{#createCI_1[*].rs.body.$.ports[*]}";
		RunFixture run = run(CREATED, ports, CREATED_FAILED).loopStarts("loop_1", List.of(), "[1, 2, 3]")
			.nodeEnds("createCI_1", List.of(0), json("{ \"id\": 101, \"ports\": [ 80, 443 ] }"))
			.nodeEnds("createCI_1", List.of(1), json("{ \"ports\": [] }"))
			.nodeEnds("createCI_1", List.of(2), json("{ \"id\": 103 }"));
		endLoop1(run, 3);

		assertAll(() -> assertEquals(List.of("101", "NO_PLACE", "103"), inEachElement(run, CREATED)),
				() -> assertEquals(List.of("[80,443]", "[]", "[]"), inEachElement(run, ports)));
	}

	@Test
	void elementsOfGivesNoElementWhenTheLoopHasNoRound() {
		RunFixture run = run(CREATED, CREATED_FAILED).loopStarts("loop_1", List.of(), "[]").loopEnds("loop_1", List.of());

		assertEquals(Optional.of(List.of()), run.elementsOf("reader_1", List.of()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("endsOfTheSecondRoundWithoutAnElement")
	void elementsOfGivesNoElementForTheSecondRoundWhenItsNodeFailedOrDidNotExecute(String description,
			Consumer<RunFixture> secondRound) {
		RunFixture run = run(CREATED, CREATED_FAILED).loopStarts("loop_1", List.of(), "[1, 2, 3]")
			.nodeEnds("createCI_1", List.of(0), json("{ \"id\": 101 }"));
		secondRound.accept(run);
		run.nodeEnds("createCI_1", List.of(2), json("{ \"id\": 103 }"));
		endLoop1(run, 3);

		assertEquals(List.of("101", "103"), inEachElement(run, CREATED));
	}

	/// The body of an error response can have the field too, but it is no created CI.
	static Stream<Arguments> endsOfTheSecondRoundWithoutAnElement() {
		Consumer<RunFixture> timeout = run -> run.nodeEndsWithoutResponse("createCI_1", List.of(1));
		Consumer<RunFixture> refusal = run -> run.nodeFailsWithResponse("createCI_1", List.of(1), request("{}"),
				refused("{ \"id\": 102 }"));
		Consumer<RunFixture> notExecuted = run -> run.readsEnd("createCI_1", List.of(1));
		return Stream.of(arguments("a timeout", timeout), arguments("a failure with a response", refusal),
				arguments("a node that did not execute", notExecuted));
	}

	@Test
	void elementsOfGivesNoElementOnlyForTheRoundInWhichEachNodeFailedWhenTheElementFormReads2Nodes() {
		RunFixture run = run(CREATED, CLOSED, CREATED_FAILED, CLOSED_FAILED)
			.loopStarts("loop_1", List.of(), "[1, 2, 3, 4]")
			.nodeEnds("createCI_1", List.of(0), json("{ \"id\": 101 }"))
			.nodeEnds("closeCI_1", List.of(0), json("{ \"id\": 901 }"))
			.nodeEndsWithoutResponse("createCI_1", List.of(1))
			.nodeEnds("closeCI_1", List.of(1), json("{ \"id\": 902 }"))
			.nodeEndsWithoutResponse("createCI_1", List.of(2))
			.readsEnd("closeCI_1", List.of(2))
			.nodeEnds("createCI_1", List.of(3), json("{ \"id\": 104 }"))
			.nodeEndsWithoutResponse("closeCI_1", List.of(3));
		endLoop1(run, 4);

		assertAll(() -> assertEquals(List.of("101", "NOT_EXECUTED", "104"), inEachElement(run, CREATED)),
				() -> assertEquals(List.of("901", "902", "NOT_EXECUTED"), inEachElement(run, CLOSED)));
	}

	@Test
	void elementsOfGives1ElementForEachRoundWhenTheElementFormReadsEachBranchOfAnIf() {
		String updated = "{#updateCI_1[*].rs.body.$.id}";
		List<OrderEntry> order = List.of(
				new Loop("loop_1",
						List.of(new If("if_1", List.of(new Step("createCI_1")), List.of(new Step("updateCI_1"))))),
				new Step("reader_1"));
		RunFixture run = aStart().withOrder(order)
			.withElementReferences("reader_1", CREATED, updated, CREATED_FAILED, "{#updateCI_1[*].failed}")
			.run(THREADS)
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), json("{ \"id\": 101 }"))
			.readsEnd("updateCI_1", List.of(0))
			.readsEnd("createCI_1", List.of(1))
			.nodeEnds("updateCI_1", List.of(1), json("{ \"id\": 202 }"));
		endLoop1(run, 2);

		assertAll(() -> assertEquals(List.of("101", "NOT_EXECUTED"), inEachElement(run, CREATED)),
				() -> assertEquals(List.of("NOT_EXECUTED", "202"), inEachElement(run, updated)));
	}

	@Test
	void elementsOfGivesNoElementForTheRoundInWhichTheScriptDidNotExecuteWhenTheElementFormReadsAScript() {
		String result = "{#script_2[*].result.$.id}";
		RunFixture run = aStart().withOrder(ORDER_WITH_SCRIPTS)
			.withElementReferences("reader_1", result)
			.run(THREADS)
			.loopStarts("loop_1", List.of(), "[1, 2, 3]")
			.scriptEnds("script_2", List.of(0), "{ \"id\": 11 }")
			.readsEnd("script_2", List.of(1))
			.scriptEnds("script_2", List.of(2), "{ \"name\": \"Router\" }");
		endLoop1(run, 3);

		assertEquals(List.of("11", "NO_PLACE"), inEachElement(run, result));
	}

	@Test
	void elementsOfGivesNoElementForAFailedRequestWhenTheRequestsOfADividedNodeAreTheSourceList() {
		RunFixture run = run(SENT, SENT_FAILED).requestEnds("getCIs_1", List.of(), 0, json("{ \"id\": 101 }"))
			.requestFails("getCIs_1", List.of(), 1, request("{}"), null)
			.requestFails("getCIs_1", List.of(), 2, request("{}"), refused("{ \"id\": 103 }"))
			.requestEnds("getCIs_1", List.of(), 3, json("{ \"id\": 104 }"))
			.dividedNodeEnds("getCIs_1", List.of(), 4, true);

		assertEquals(List.of("101", "104"), inEachElement(run, SENT));
	}

	@Test
	void elementsOfGivesOnlyTheRequestsWithAResultWhenTheDividedNodeStoppedAfterAFailure() {
		RunFixture run = run(SENT, SENT_FAILED).requestEnds("getCIs_1", List.of(), 0, json("{ \"id\": 101 }"))
			.requestFails("getCIs_1", List.of(), 1, request("{}"), null)
			.dividedNodeEnds("getCIs_1", List.of(), 2, true);
		RunFixture empty = run(SENT, SENT_FAILED).dividedNodeEnds("getCIs_1", List.of(), 0, false);

		assertAll(() -> assertEquals(List.of("101"), inEachElement(run, SENT)),
				() -> assertEquals(Optional.of(List.of()), empty.elementsOf("reader_1", List.of())));
	}

	/// In the LOOP, `[*]` selects each request of the own round. After the LOOP, it selects each round.
	@Test
	void elementsOfGivesTheRequestsOfTheOwnRoundOrTheRoundsWhenTheDividedNodeIsInALoop() {
		String eachRequest = "{#createCI_1[*][*].rs.body.$.id}";
		RunFixture run = aStart().withOrder(ORDER_WITH_LOOPS)
			.withElementReferences("closeCI_1", CREATED, CREATED_FAILED)
			.withElementReferences("reader_1", eachRequest, CREATED_FAILED)
			.run(THREADS)
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.requestEnds("createCI_1", List.of(0), 0, json("{ \"id\": 101 }"))
			.requestEnds("createCI_1", List.of(1), 0, json("{ \"id\": 201 }"))
			.requestEnds("createCI_1", List.of(1), 1, json("{ \"id\": 202 }"))
			.dividedNodeEnds("createCI_1", List.of(0), 1, false)
			.dividedNodeEnds("createCI_1", List.of(1), 2, false);

		assertAll(() -> assertEquals(List.of("101"), inEachElement(run, "closeCI_1", List.of(0), CREATED)),
				() -> assertEquals(List.of("201", "202"), inEachElement(run, "closeCI_1", List.of(1), CREATED)));

		run.readsEnd("closeCI_1", List.of(0)).readsEnd("closeCI_1", List.of(1));
		endLoop1(run, 2);

		assertEquals(List.of("[101]", "[201,202]"), inEachElement(run, eachRequest));
	}

	/// The node is then failed in this round. Without a request, it is done and gives an empty list.
	@Test
	void elementsOfGivesNoElementForTheRoundWhen1RequestOfTheDividedNodeFailed() {
		String eachRequest = "{#createCI_1[*][*].rs.body.$.id}";
		RunFixture run = run(eachRequest, CREATED_FAILED).loopStarts("loop_1", List.of(), "[1, 2, 3, 4]")
			.requestEnds("createCI_1", List.of(0), 0, json("{ \"id\": 101 }"))
			.requestEnds("createCI_1", List.of(0), 1, json("{ \"id\": 102 }"))
			.dividedNodeEnds("createCI_1", List.of(0), 2, false)
			.requestEnds("createCI_1", List.of(1), 0, json("{ \"id\": 201 }"))
			.requestFails("createCI_1", List.of(1), 1, request("{}"), null)
			.dividedNodeEnds("createCI_1", List.of(1), 2, true)
			.readsEnd("createCI_1", List.of(2))
			.dividedNodeEnds("createCI_1", List.of(3), 0, false);
		endLoop1(run, 4);

		assertEquals(List.of("[101,102]", "[]"), inEachElement(run, eachRequest));
	}

	@Test
	void elementsOfGivesNoElementOnlyForTheOuterRoundWithoutASuccessfulInnerRoundWhenTheNodeIsIn2Loops() {
		RunFixture run = run(PORT, PORT_FAILED).loopStarts("loop_1", List.of(), "[1, 2, 3, 4, 5, 6]");
		innerRounds(run, 0, Optional.empty(), Optional.empty());
		innerRounds(run, 1, Optional.of(201), Optional.empty());
		innerRounds(run, 2);
		run.readsEnd("loop_2", List.of(3));
		run.loopStarts("loop_2", List.of(4), "[1]").readsEnd("createPort_1", List.of(4, 0));
		run.roundEnds("loop_2", List.of(4, 0)).loopEnds("loop_2", List.of(4));
		innerRounds(run, 5, Optional.of(601), Optional.of(602));
		endLoop1(run, 6);

		assertEquals(List.of("[201,null]", "[601,602]"), inEachElement(run, PORT));
	}

	/// Only the inner round that the reference selects decides, so the results of the other inner rounds have no effect.
	@Test
	void elementsOfGivesNoElementForTheOuterRoundWithoutASuccessInTheSelectedInnerRoundWhenTheReferenceHasItsNumber() {
		String first = "{#createPort_1[*][0].rs.body.$.id}";
		RunFixture run = run(first, "{#createPort_1[*][0].failed}").loopStarts("loop_1", List.of(), "[1, 2, 3, 4]");
		innerRounds(run, 0, Optional.empty(), Optional.of(102));
		innerRounds(run, 1, Optional.of(201), Optional.empty());
		run.loopStarts("loop_2", List.of(2), "[1, 2]")
			.readsEnd("createPort_1", List.of(2, 0))
			.nodeEnds("createPort_1", List.of(2, 1), json("{ \"id\": 302 }"))
			.roundEnds("loop_2", List.of(2, 0))
			.roundEnds("loop_2", List.of(2, 1))
			.loopEnds("loop_2", List.of(2));
		innerRounds(run, 3, Optional.of(401), Optional.of(402));
		endLoop1(run, 4);

		assertEquals(List.of("201", "401"), inEachElement(run, first));
	}

	/// The outer round gives an element when 1 of the 2 nodes succeeded in it.
	@Test
	void elementsOfGivesNoElementOnlyForTheRoundWithoutASuccessWhenTheElementFormReadsTheOuterAndTheInnerLoop() {
		RunFixture run = run(CREATED, PORT, CREATED_FAILED, PORT_FAILED).loopStarts("loop_1", List.of(), "[1, 2, 3]")
			.nodeEnds("createCI_1", List.of(0), json("{ \"id\": 101 }"));
		innerRounds(run, 0);
		run.nodeEndsWithoutResponse("createCI_1", List.of(1));
		innerRounds(run, 1, Optional.empty(), Optional.empty());
		run.nodeEndsWithoutResponse("createCI_1", List.of(2));
		innerRounds(run, 2, Optional.empty(), Optional.of(302));
		endLoop1(run, 3);

		assertAll(() -> assertEquals(List.of("101", "NOT_EXECUTED"), inEachElement(run, CREATED)),
				() -> assertEquals(List.of("[]", "[null,302]"), inEachElement(run, PORT)));
	}

	/// The node fails in each inner round without an `id`.
	@SafeVarargs
	private static void innerRounds(RunFixture run, int outer, Optional<Integer>... ids) {
		run.loopStarts("loop_2", List.of(outer), Collections.nCopies(ids.length, 1));
		for (int inner = 0; inner < ids.length; inner++) {
			List<Integer> rounds = List.of(outer, inner);
			ids[inner].ifPresentOrElse(id -> run.nodeEnds("createPort_1", rounds, json("{ \"id\": " + id + " }")),
					() -> run.nodeEndsWithoutResponse("createPort_1", rounds));
			run.roundEnds("loop_2", rounds);
		}
		run.loopEnds("loop_2", List.of(outer));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("sourceListsWithoutAValue")
	void elementsOfGivesNoListAndViewOfTheReasonWhenTheSourceListHasNoValue(String description,
			List<String> references, Consumer<RunFixture> end, ValueAnswer reason) {
		RunFixture run = aStart().withOrder(ORDER_WITH_LOOPS)
			.withLimits(new PathLimits(1, 5, 1000))
			.withElementReferences("reader_1", references.toArray(String[]::new))
			.run(THREADS);
		end.accept(run);

		assertAll(() -> assertEquals(Optional.empty(), run.elementsOf("reader_1", List.of())),
				() -> assertEquals(reason, run.ask(references.getFirst())));
	}

	static Stream<Arguments> sourceListsWithoutAValue() {
		Consumer<RunFixture> notExecuted = run -> run.readsEnd("getCIs_1");
		Consumer<RunFixture> noLoop = run -> run.readsEnd("loop_3");
		Consumer<RunFixture> text = run -> run.nodeEnds("getCIs_1", ResponseFixture.ofType("text/plain", "Router"));
		Consumer<RunFixture> large = run -> run.nodeEnds("getCIs_1", ResponseFixture.jsonOfBytes(ResponseFixture.MB + 1));
		return Stream.of(
				arguments("a node that did not execute", List.of(ID), notExecuted,
						new Missing(MissingReason.NOT_EXECUTED)),
				arguments("a LOOP that did not execute",
						List.of("{#report_1[*].rs.body.$.id}", "{#report_1[*].failed}"), noLoop,
						new Missing(MissingReason.NOT_EXECUTED)),
				arguments("a body without JSON", List.of(ID), text, new Missing(MissingReason.NOT_READABLE)),
				arguments("a body above the limit", List.of(ID), large,
						new ValueAnswer.AboveLimit(ExceededLimit.RESPONSE_SIZE)));
	}

	@Test
	void elementsOfHidesOnlyThePartWithTheSecretWhenTheHeaderOfEachRoundGotASecret() {
		String header = "{#createCI_1[*].rq.header.$.Authorization}";
		String title = "{#createCI_1[*].rq.body.$.title}";
		String credential = "Credential-" + UUID.randomUUID();
		RunFixture run = run(header, title, CREATED_FAILED).loopStarts("loop_1", List.of(), "[1, 2]");
		for (int round = 0; round < 2; round++) {
			run.nodeEnds("createCI_1", List.of(round), requestWithSecretIn("header",
					"{ \"header\": { \"Authorization\": \"" + credential + "\" }, \"body\": { \"title\": " + round + " } }"),
					json("{}"));
		}
		endLoop1(run, 2);

		assertEquals(List.of("0", "1"), inEachElement(run, title));
		elementsOf(run).forEach(view -> assertEquals(new SecretInRequest(),
				view.answer(new ReferenceValue(RunFixture.read(header)))));
	}

	/// The source list can have very many large elements, so the run keeps only the fields that the element form reads.
	@Test
	void nodeEndedKeepsOnlyTheFieldsOfTheElementFormUntilTheReadsOfTheReaderEnd() {
		RunFixture run = run(ID).nodeEnds("getCIs_1", json(TICKETS));

		assertAll(() -> assertEquals(List.of("1", "2", "3"), inEachElement(run, ID)),
				() -> assertTrue(run.data().keptValues().stream().noneMatch(text -> text.contains("ocUnread")),
						"the run keeps a field that no node reads"));

		run.readsEnd("reader_1");

		assertEquals(List.of(), List.copyOf(run.data().keptValues()));
	}

	/// The `failed` that the user wrote is a field of the element, and only the `failed` of the whole round decides.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', value = { "{#createCI_1[*][*].failed} | [false,false]",
			"{#createCI_1[*][0].failed} | false" })
	void elementsOfGivesNoElementForAFailedRoundWhenTheElementFormHasTheFailedOfItsRequests(String reference,
			String expected) {
		RunFixture run = run(reference, CREATED_FAILED).loopStarts("loop_1", List.of(), "[1, 2]")
			.requestEnds("createCI_1", List.of(0), 0, json("{}"))
			.requestEnds("createCI_1", List.of(0), 1, json("{}"))
			.dividedNodeEnds("createCI_1", List.of(0), 2, false)
			.requestEnds("createCI_1", List.of(1), 0, json("{}"))
			.requestFails("createCI_1", List.of(1), 1, request("{}"), null)
			.dividedNodeEnds("createCI_1", List.of(1), 2, true);
		endLoop1(run, 2);

		assertEquals(List.of(expected), inEachElement(run, reference));
	}

	@Test
	void elementsOfGivesTheLimitWhenTheReadOfTheElementsOfALoopItemIsAboveIt() {
		String tag = "{#loop_1.item.$.tags[*].id}";
		try (EvaluationThreads threads = threadsWithoutMemoryForElements()) {
			RunFixture run = aStart().withOrder(ORDER_WITH_LOOPS)
				.withElementReferences("closeCI_1", tag)
				.run(threads)
				.loopStarts("loop_1", List.of(), "[ { \"tags\": [ { \"id\": \"a\" } ] } ]");

			assertEquals(new ValueAnswer.AboveLimit(ExceededLimit.MEMORY),
					answerWithoutAList(run, "closeCI_1", List.of(0), tag));
		}
	}

	@Test
	void elementsOfGivesTheLimitOfItsReadWhenAFieldOutsideTheElementFormHasTheSameReference() {
		try (EvaluationThreads threads = threadsWithoutMemoryForElements()) {
			RunFixture run = aStart(TITLE).withOrder(ORDER_WITH_LOOPS)
				.withElementReferences("reader_1", TITLE)
				.run(threads)
				.nodeEnds("getCIs_1", json(TICKETS));

			assertAll(() -> assertValue("[\"Router\",\"Printer\"]", run.ask(TITLE)),
					() -> assertEquals(new ValueAnswer.AboveLimit(ExceededLimit.MEMORY),
							answerWithoutAList(run, "reader_1", List.of(), TITLE)));
		}
	}

	/// The check of a reference counts 1 digit for the number of a round, so only round 10 makes this path too long.
	@Test
	void elementsOfGivesTheMissingPlaceWhenTheNumberOfTheRoundMakesThePathTooLong() {
		String reference = "{#getCIs_1.rs.body.$[{#loop_3.index}]." + "n".repeat(487) + "[*]}";
		RunFixture run = start("report_1", reference).nodeEnds("getCIs_1", json("[]"))
			.loopStarts("loop_3", List.of(), Collections.nCopies(11, 1));

		assertAll(() -> assertEquals(Optional.of(List.of()), run.elementsOf("report_1", List.of(9))),
				() -> assertEquals(new Missing(MissingReason.NO_PLACE),
						answerWithoutAList(run, "report_1", List.of(10), reference)));
	}

	/// The answer of the view that the run gives when the read of the source list gave no list.
	private static ValueAnswer answerWithoutAList(RunFixture run, String reader, List<Integer> rounds,
			String reference) {
		return assertInstanceOf(ElementViews.WithoutAList.class, run.data().elementsOf(reader, rounds)).view()
			.answer(new ReferenceValue(RunFixture.read(reference)));
	}

	private static void endLoop1(RunFixture run, int rounds) {
		for (int round = 0; round < rounds; round++) {
			run.roundEnds("loop_1", List.of(round));
		}
		run.loopEnds("loop_1", List.of());
	}

	private static ReceivedResponse refused(String body) {
		return new ReceivedResponse(422, Map.of("Content-Type", List.of("application/json")), body);
	}

	private static RunFixture run(String... elementReferences) {
		return start("reader_1", elementReferences);
	}

	private static RunFixture start(String reader, String... elementReferences) {
		return RunStartFixture.aStart()
			.withOrder(ORDER_WITH_LOOPS)
			.withElementReferences(reader, elementReferences)
			.run(THREADS);
	}

	private static List<RunValues> elementsOf(RunFixture run) {
		return run.elementsOf("reader_1", List.of()).orElseThrow();
	}

	private static List<String> inEachElement(RunFixture run, String reference) {
		return inEachElement(run, "reader_1", List.of(), reference);
	}

	/// For each element, its JSON value or the reason why it has none.
	private static List<String> inEachElement(RunFixture run, String reader, List<Integer> rounds, String reference) {
		return run.elementsOf(reader, rounds)
			.orElseThrow()
			.stream()
			.map(view -> view.answer(new ReferenceValue(RunFixture.read(reference))))
			.map(answer -> switch (answer) {
				case Value(Object value, boolean _) -> jsonOf(value);
				case Missing(MissingReason reason) -> reason.name();
				case SecretInRequest _, ValueAnswer.AboveLimit _ -> answer.toString();
			})
			.toList();
	}

}
