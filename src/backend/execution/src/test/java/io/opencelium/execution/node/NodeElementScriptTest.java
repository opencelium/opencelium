package io.opencelium.execution.node;

import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.RecordedRequestResults;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.assertion.SplitAssertions.assertDivided;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.ID;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.TITLE;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.elements;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.ticket;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.ticketWithoutTitle;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.withElementForm;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.withoutASourceList;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.fill;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.scriptOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendElements;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS_PATH;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.bodiesIn;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.inPartsOf;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.json;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.ticketsIn;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// `ID`, `TITLE`, `OPTIONAL_ID` and `OPTIONAL_TITLE` in a body are references.
@Timeout(60)
class NodeElementScriptTest {

	private static final String ALIAS = "createTickets_1";

	private static final String BODY = "/draft/nodes/createTickets_1/request/body";

	private static final String CODE = "return ticket;";

	private static final String OPTIONAL_ID = ID.replace("}", "?}");

	private static final String OPTIONAL_TITLE = TITLE.replace("}", "?}");

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
		externalSystem.start();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void forgetTheRequestsAndAnswerEachOne() {
		externalSystem.resetAll();
		externalSystem.stubFor(any(anyUrl()).willReturn(json(200, "{}")));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{ "$oc_expr": "upper(TITLE)" }                       | [ "ROUTER", "PRINTER" ]
			{ "open": { "$oc_expr": "ID == 2" } }                | [ { "open": false }, { "open": true } ]
			{ "id": "ID", "text": { "$oc_expr": "concat('T-', TITLE)" } } | [ { "id": 1, "text": "T-Router" }, { "id": 2, "text": "T-Printer" } ]
			{ "tags": [ "x", { "$oc_expr": "lower(TITLE)" } ] }  | [ { "tags": [ "x", "router" ] }, { "tags": [ "x", "printer" ] } ]
			""")
	void sendSends1ResultForEachElementWhenTheElementFormHasAnExpression(String entry, String expected) {
		send(aNode("{ \"tickets\": [ " + entry + " ] }"), FakeRunScriptEngine.returning("null"), ticket(1, "Router"),
				ticket(2, "Printer"));

		assertEquals(List.of(valueOf(expected)), ticketsIn(externalSystem));
	}

	@Test
	void sendUsesTheOtherOperandOnlyForTheElementWithoutAValueWhenAnExpressionHasOrElse() {
		String title = TITLE.replace("}", "?}");

		send(aNode("{ \"tickets\": [ { \"$oc_expr\": \"" + title + " orElse concat('T-', ID)\" } ] }"),
				FakeRunScriptEngine.returning("null"),
				new FakeRunValues().withValue(title, "Router").withValue(ID, "1"),
				new FakeRunValues().withMissing(title, MissingReason.NO_PLACE).withValue(ID, "2"));

		assertEquals(List.of(List.of("Router", "T-2")), ticketsIn(externalSystem));
	}

	@Test
	void sendRunsTheScript1TimeForEachElementWithItsInputsWhenAScriptIsInTheElementForm() {
		FakeRunScriptEngine engine = inOrder(returned("{ \"n\": 1 }"), returned("null"), returned("[ 3 ]"));
		String script = scriptOf(CODE, "{ \"id\": \"ID\", \"title\": \"Ticket TITLE\", \"source\": \"nightly\" }");

		send(aNode("{ \"tickets\": [ { \"id\": \"ID\", \"ticket\": " + script + " } ] }"), engine, ticket(1, "Router"),
				ticket(2, "Printer"), ticket(3, "Phone"));

		assertEquals(
				List.of(valueOf("{ \"id\": 1, \"title\": \"Ticket Router\", \"source\": \"nightly\" }"),
						valueOf("{ \"id\": 2, \"title\": \"Ticket Printer\", \"source\": \"nightly\" }"),
						valueOf("{ \"id\": 3, \"title\": \"Ticket Phone\", \"source\": \"nightly\" }")),
				engine.runs().stream().map(run -> valueOf(run.inputs())).toList());
		assertEquals(List.of(valueOf("""
				[ { "id": 1, "ticket": { "n": 1 } }, { "id": 2, "ticket": null }, { "id": 3, "ticket": [ 3 ] } ]""")),
				ticketsIn(externalSystem));
	}

	@Test
	void sendSendsTheResultsAsTheElementsWhenTheEntryIsAScript() {
		FakeRunScriptEngine engine = inOrder(returned("{ \"id\": 1 }"), returned("\"Printer\""));

		send(aNode("{ \"tickets\": [ " + scriptOf(CODE, "{ \"id\": \"ID\" }") + " ] }"), engine, ticket(1, "Router"),
				ticket(2, "Printer"));

		assertEquals(List.of(valueOf("[ { \"id\": 1 }, \"Printer\" ]")), ticketsIn(externalSystem));
	}

	@Test
	void sendRunsAScriptOutsideTheElementForm1TimeWhenTheListHas3Elements() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("\"nightly\"");

		send(aNode("{ \"source\": " + scriptOf(CODE) + ", \"tickets\": [ { \"id\": \"ID\" } ] }"), engine,
				ticket(1, "Router"), ticket(2, "Printer"), ticket(3, "Phone"));

		assertEquals(1, engine.runs().size(), "the runs of the script");
		assertEquals(List.of(valueOf("""
				{ "source": "nightly", "tickets": [ { "id": 1 }, { "id": 2 }, { "id": 3 } ] }""")),
				bodiesIn(externalSystem));
	}

	/// An external system can choose the result, so a placeholder in it must never get the value of an item.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{password}", "\\{password}", "{#global.token}", ID })
	void sendSendsTheResultUnchangedWhenItHasTheFormOfAPlaceholderOrOfAReference(String text) {
		String result = "\"" + text.replace("\\", "\\\\") + "\"";

		send(aNode("{ \"tickets\": [ { \"x\": " + scriptOf(CODE, "{ \"id\": \"ID\" }") + " } ] }"),
				FakeRunScriptEngine.returning(result), ticket(1, "Router"));

		assertEquals(List.of(valueOf("[ { \"x\": " + result + " } ]")), ticketsIn(externalSystem));
	}

	@Test
	void fillGivesTheLineAndTheNumberOfTheElementAndRunsTheScriptNotAgainWhenItFails() {
		FakeRunScriptEngine engine = inOrder(returned("1"), new ScriptOutcome.Failed("TypeError", 1), returned("3"));

		NodeFillResult result = fillEach("{ \"tickets\": [ { \"x\": " + scriptOf(CODE, "{ \"title\": \"TITLE\" }") + " } ] }",
				engine, ticket(1, HIDDEN), ticket(2, HIDDEN), ticket(3, HIDDEN));

		assertOnlyError(new NodeError(ALIAS, List.of(), BODY + "/tickets/0/x/$oc_script", NodeErrorCode.SCRIPT_FAILED,
				null, null, 1, "TypeError", "", 1), result);
		assertEquals(2, engine.runs().size(), "the runs of the script");
	}

	@Test
	void fillGivesTheNumberOfTheElementAndRunsTheScriptNotAgainWhenAnInputHasNoValue() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("5");

		NodeFillResult result = fillEach("{ \"tickets\": [ { \"x\": " + scriptOf(CODE, "{ \"title\": \"TITLE\" }") + " } ] }",
				engine, ticket(1, HIDDEN), ticketWithoutTitle(2), ticket(3, HIDDEN));

		assertOnlyError(new NodeError(ALIAS, List.of(), BODY + "/tickets/0/x/$oc_script/inputs/title",
				NodeErrorCode.MISSING_VALUE, MissingReason.NO_PLACE, null, null, null, "", 1), result);
		assertEquals(1, engine.runs().size(), "the runs of the script");
	}

	/// No element exists, so a script has nothing to calculate. Its error would stop a run that has only an empty list.
	@ParameterizedTest(name = "{0}")
	@MethodSource("entriesWithAScriptThatPermitMissingValues")
	void sendRunsNoScriptAndTreatsTheListAsEmptyWhenTheSourceListHasNoValueAndTheInputsPermitIt(String entry) {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.Failed("TypeError", 3));

		NodeResult result = sendElements(action, aNode("{ \"tickets\": [ " + entry + " ] }"), withoutAValue(),
				withoutASourceList(withoutAValue()), engine, FakeNodeSecrets.none(), new RecordedRequestResults());

		assertDivided(0, 0, 0, List.of(), result);
		assertEquals(List.of(), engine.runs(), "the runs of the script");
	}

	static Stream<Arguments> entriesWithAScriptThatPermitMissingValues() {
		String script = scriptOf(CODE, "{ \"id\": \"OPTIONAL_ID\", \"title\": \"OPTIONAL_TITLE\", \"source\": \"nightly\" }");
		return Stream.of(arguments(script), arguments("{ \"id\": \"OPTIONAL_ID\", \"x\": " + script + " }"),
				arguments("{ \"id\": \"OPTIONAL_ID\", \"x\": " + scriptOf(CODE) + " }"));
	}

	@Test
	void fillGivesTheErrorOfTheInputWithoutANumberAndRunsNoScriptWhenTheSourceListHasNoValue() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("5");
		String script = scriptOf(CODE, "{ \"id\": \"OPTIONAL_ID\", \"title\": \"TITLE\" }");

		FakeRunValues values = withoutAValue().withMissing(TITLE, MissingReason.NOT_EXECUTED);

		NodeFillResult result = fill(action, aNode("{ \"tickets\": [ { \"x\": " + script + " } ] }"), List.of(), values,
				withoutASourceList(values), engine);

		assertOnlyError(new NodeError(ALIAS, List.of(), BODY + "/tickets/0/x/$oc_script/inputs/title",
				NodeErrorCode.MISSING_VALUE, MissingReason.NOT_EXECUTED, null, null, null, "", null), result);
		assertEquals(List.of(), engine.runs(), "the runs of the script");
	}

	private static FakeRunValues withoutAValue() {
		return new FakeRunValues().withMissing(OPTIONAL_ID, MissingReason.NOT_EXECUTED)
			.withMissing(OPTIONAL_TITLE, MissingReason.NOT_EXECUTED);
	}

	/// A next script would need the same time again, and other runs wait for its thread.
	@Test
	void fillStartsNoOtherScriptWhenAScriptIsAboveALimit() {
		FakeRunScriptEngine engine = FakeRunScriptEngine
			.thatRuns(new ScriptOutcome.AboveLimit(ScriptOutcome.Limit.MEMORY, 128));
		String script = scriptOf(CODE, "{ \"id\": \"ID\" }");

		NodeFillResult result = fillEach("{ \"tickets\": [ { \"x\": " + script + ", \"y\": " + script + " } ] }", engine,
				ticket(1, "Router"), ticket(2, "Printer"), ticket(3, "Phone"));

		List<NodeError> errors = errorsOf(result);
		assertAll(() -> assertEquals(List.of(NodeErrorCode.ABOVE_LIMIT), errors.stream().map(NodeError::code).toList()),
				() -> assertEquals(0, errors.getFirst().element(), "the number of the element"),
				() -> assertEquals(1, engine.runs().size(), "the runs of the 2 scripts"));
	}

	private static FakeRunScriptEngine inOrder(ScriptOutcome... outcomes) {
		Iterator<ScriptOutcome> next = List.of(outcomes).iterator();
		return FakeRunScriptEngine.thatRuns(_ -> next.next());
	}

	private static ScriptOutcome returned(String json) {
		return new ScriptOutcome.Returned(json);
	}

	private void send(NodeInput node, RunScriptEngine engine, RunValues... tickets) {
		sendElements(action, node, new FakeRunValues(), elements(tickets), engine,
				FakeNodeSecrets.withProtectedValue("password", "Password-" + UUID.randomUUID()),
				new RecordedRequestResults());
	}

	private NodeFillResult fillEach(String body, RunScriptEngine engine, RunValues... tickets) {
		return fill(action, aNode(body), List.of(), new FakeRunValues(), elements(tickets), engine);
	}

	private static NodeInput aNode(String body) {
		String request = "\"request\": { \"body\": " + body.replace("OPTIONAL_TITLE", OPTIONAL_TITLE)
			.replace("OPTIONAL_ID", OPTIONAL_ID)
			.replace("TITLE", TITLE)
			.replace("ID", ID) + " }";
		return withElementForm(node(ALIAS, operationOf("POST", "{url}" + TICKETS_PATH, request),
				NodeConnectorFixture.aConnector(systemUrl()).build()), inPartsOf(100));
	}

	/// The words of the message are free, but it must have some, and the result must show no value of an element.
	private static void assertOnlyError(NodeError expected, NodeFillResult result) {
		List<NodeError> errors = errorsOf(result);
		assertEquals(List.of(expected),
				errors.stream()
					.map(error -> new NodeError(error.alias(), error.round(), error.path(), error.code(), error.reason(),
							error.position(), error.line(), error.error(), "", error.element()))
					.toList());
		assertAll(() -> assertFalse(errors.getFirst().message().isBlank(), "the message"),
				() -> assertFalse(result.toString().contains(HIDDEN), "a value of an element in " + result));
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

}
