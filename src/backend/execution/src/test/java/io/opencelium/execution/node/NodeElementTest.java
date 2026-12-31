package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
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

import io.opencelium.common.workflow.OnError;
import io.opencelium.common.workflow.WhenEmpty;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.RecordedRequestResults;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.SplitAssertions.assertDivided;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.ID;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.TITLE;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.elements;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.ticket;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.withElementForm;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.withoutASourceList;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.scriptOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendElements;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSplit;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS_PATH;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.bodiesIn;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.inPartsOf;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.json;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.splitOf;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.ticketsIn;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.upToBytes;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// `ID`, `TITLE`, `TAGS`, `TEAM` and `NUMBER` in a body are references.
@Timeout(60)
class NodeElementTest {

	private static final String TAGS = "{#getTickets_1.rs.body.$.result[*].tags[*]}";

	private static final String TEAM = "{#global.team}";

	private static final String NUMBER = "{#global.number}";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final RecordedRequestResults results = new RecordedRequestResults();

	private final String password = "Password-" + UUID.randomUUID();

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
		externalSystem.stubFor(any(anyUrl()).willReturn(json(200, "{ \"token\": \"t-1\" }")));
	}

	@ParameterizedTest(name = "a node with the type {0}")
	@ValueSource(strings = { "request", "operation" })
	void sendSends1ObjectForEachElementInTheirOrderWhenTheEntryIsAnObject(String type) {
		NodeInput node = aNode(type, """
				{ "source": "nightly", "tickets": [ { "id": "ID", "title": "TITLE", "kind": "incident" } ] }""");

		NodeResult result = send(withElementForm(node, inPartsOf(2)), new FakeRunValues(),
				ticket(1, "Router"), ticket(2, "Printer"), ticket(3, "Phone"));

		assertDivided(2, 2, 0, List.of(), result);
		assertEquals(List.of(valueOf("""
				{ "source": "nightly", "tickets": [ { "id": 1, "title": "Router", "kind": "incident" },
				                                    { "id": 2, "title": "Printer", "kind": "incident" } ] }"""),
				valueOf("""
						{ "source": "nightly", "tickets": [ { "id": 3, "title": "Phone", "kind": "incident" } ] }""")),
				bodiesIn(externalSystem));
	}

	@Test
	void sendSendsAListOfSingleValuesWithTheirJsonTypesWhenTheEntryIsASingleReference() {
		NodeInput node = aNode("request", "{ \"tickets\": [ \"TITLE\" ] }");

		send(withElementForm(node, inPartsOf(null)), new FakeRunValues(), ticket(1, "Router"), ticket(2, null),
				ticket(3, 7), ticket(4, ""), ticket(5, List.of("a", 5)), ticket(6, Map.of("name", "Printer")));

		assertEquals(List.of(valueOf("[ \"Router\", null, 7, \"\", [ \"a\", 5 ], { \"name\": \"Printer\" } ]")),
				ticketsIn(externalSystem));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			"Ticket ID: TITLE"                         | [ "Ticket 1: Router", "Ticket 2: Printer" ]
			{ "text": "ID/TEAM" }                      | [ { "text": "1/blue" }, { "text": "2/blue" } ]
			{ "id": "ID", "tags": "TAGS" }             | [ { "id": 1, "tags": [ "a", "b" ] }, { "id": 2, "tags": [] } ]
			{ "id": "ID", "team": "TEAM" }             | [ { "id": 1, "team": "blue" }, { "id": 2, "team": "blue" } ]
			{ "ids": [ "ID", 5, "TEAM" ], "list": [] } | [ { "ids": [ 1, 5, "blue" ], "list": [] }, { "ids": [ 2, 5, "blue" ], "list": [] } ]
			{ "rows": [ { "id": "ID" }, { "id": 7 } ] } | [ { "rows": [ { "id": 1 }, { "id": 7 } ] }, { "rows": [ { "id": 2 }, { "id": 7 } ] } ]
			{ "a": { "b": { "title": "TITLE" } }, "c": null, "d": true } | [ { "a": { "b": { "title": "Router" } }, "c": null, "d": true }, { "a": { "b": { "title": "Printer" } }, "c": null, "d": true } ]
			""")
	void sendFillsEachFieldFromTheCurrentElementWhenTheEntryHasOtherFields(String entry, String expected) {
		NodeInput node = aNode("request", "{ \"tickets\": [ " + entry + " ] }");

		send(withElementForm(node, inPartsOf(100)), new FakeRunValues(),
				ticket(1, "Router").withValue(TAGS, List.of("a", "b")).withValue(TEAM, "blue"),
				ticket(2, "Printer").withValue(TAGS, List.of()).withValue(TEAM, "blue"));

		assertEquals(List.of(valueOf(expected)), ticketsIn(externalSystem));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			$                  | [ ENTRY ]
			$.data.tickets     | { "data": { "tickets": [ ENTRY ], "team": "blue" }, "tickets": [ 7 ] }
			$.tickets[1].notes | { "tickets": [ { "notes": [ 7 ] }, { "id": 5, "notes": [ ENTRY ] } ] }
			""")
	void sendFillsOnlyTheArrayAtThePlaceWhenTheBodyHasOtherArrays(String list, String body) {
		NodeInput node = aNode("request", body.replace("ENTRY", "{ \"id\": \"ID\" }"));

		send(withElementForm(node, splitOf(list, null, WhenEmpty.SKIP)), new FakeRunValues(), ticket(1, "Router"),
				ticket(2, "Printer"));

		assertEquals(List.of(valueOf(body.replace("ENTRY", "{ \"id\": 1 }, { \"id\": 2 }"))), bodiesIn(externalSystem));
	}

	@Test
	void sendGivesTheFullListToAFieldOutsideTheElementFormWhenItHasTheSameReference() {
		NodeInput node = aNode("request", """
				{ "tickets": [ { "id": "ID" } ], "all": "ID", "number": { "$oc_expr": "length(ID)" } }""");

		send(withElementForm(node, inPartsOf(1)), new FakeRunValues().withValue(ID, List.of(1, 2)), ticket(1, "Router"),
				ticket(2, "Printer"));

		assertEquals(List.of(valueOf("{ \"tickets\": [ { \"id\": 1 } ], \"all\": [ 1, 2 ], \"number\": 2 }"),
				valueOf("{ \"tickets\": [ { \"id\": 2 } ], \"all\": [ 1, 2 ], \"number\": 2 }")), bodiesIn(externalSystem));
	}

	@Test
	void sendSendsNullForTheFieldWhenAReferenceWithoutAValuePermitsIt() {
		String title = TITLE.replace("}", "?}");
		NodeInput node = aNode("request", "{ \"tickets\": [ { \"id\": \"ID\", \"title\": \"" + title + "\" } ] }");

		NodeResult result = send(withElementForm(node, inPartsOf(100)), new FakeRunValues(),
				ticket(1, "Router").withValue(title, "Router"),
				ticket(2, "Printer").withMissing(title, MissingReason.NO_PLACE),
				ticket(3, "Phone").withValue(title, "Phone"));

		assertDivided(1, 1, 0, List.of(), result);
		assertEquals(List.of(valueOf("""
				[ { "id": 1, "title": "Router" }, { "id": 2, "title": null }, { "id": 3, "title": "Phone" } ]""")),
				ticketsIn(externalSystem));
	}

	@Test
	void sendTreatsTheListAsEmptyWhenTheSourceListHasNoElement() {
		NodeInput node = aNode("operation", "{ \"source\": \"nightly\", \"tickets\": [ { \"id\": \"ID\" } ] }");

		NodeResult skipped = send(withElementForm(node, splitOf("$.tickets", 100, WhenEmpty.SKIP)), new FakeRunValues());

		assertDivided(0, 0, 0, List.of(), skipped);
		assertEquals(List.of(), requestsAtTheExternalSystem());

		NodeResult sent = send(withElementForm(node, splitOf("$.tickets", 100, WhenEmpty.SEND)), new FakeRunValues());

		assertDivided(1, 1, 0, List.of(), sent);
		assertEquals(List.of(valueOf("{ \"source\": \"nightly\", \"tickets\": [] }")), bodiesIn(externalSystem));
	}

	/// The engine must not invent an element that has only `null` and constant values.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"TITLE?\"", "{ \"id\": \"ID?\", \"title\": \"TITLE?\" }",
			"{ \"id\": \"ID?\", \"kind\": \"incident\" }", "{ \"title\": { \"$oc_expr\": \"TITLE? orElse 'none'\" } }",
			"{ \"id\": \"ID?\", \"title\": { \"$oc_expr\": \"TITLE? orElse 'none'\" }, \"kind\": \"incident\" }" })
	void sendTreatsTheListAsEmptyWhenTheSourceListHasNoValueAndTheEntryPermitsIt(String entry) {
		String id = ID.replace("}", "?}");
		String title = TITLE.replace("}", "?}");
		NodeInput node = aNode("request", "{ \"source\": \"nightly\", \"tickets\": [ "
				+ entry.replace("ID?", id).replace("TITLE?", title) + " ] }");
		FakeRunValues values = new FakeRunValues().withMissing(id, MissingReason.NOT_EXECUTED)
			.withMissing(title, MissingReason.NOT_EXECUTED);

		NodeResult skipped = sendWithoutASourceList(
				withElementForm(node, splitOf("$.tickets", 100, WhenEmpty.SKIP)), values);

		assertDivided(0, 0, 0, List.of(), skipped);
		assertEquals(List.of(), requestsAtTheExternalSystem());

		NodeResult sent = sendWithoutASourceList(withElementForm(node, splitOf("$.tickets", 100, WhenEmpty.SEND)),
				values);

		assertDivided(1, 1, 0, List.of(), sent);
		assertEquals(List.of(valueOf("{ \"source\": \"nightly\", \"tickets\": [] }")), bodiesIn(externalSystem));
	}

	@Test
	void sendNamesTheNumberOfTheElementWhenItIsTooLarge() {
		NodeInput node = aNode("request", "{ \"tickets\": [ { \"id\": \"ID\", \"title\": \"TITLE\" } ] }");

		NodeResult result = send(withElementForm(node, upToBytes(1000, null, OnError.CONTINUE)), new FakeRunValues(),
				ticket(1, "Router"), ticket(2, "x".repeat(1000)), ticket(3, "Phone"));

		assertDivided(3, 2, 1, List.of("request 1 element 1 ELEMENT_TOO_LARGE"), result);
		assertEquals(List.of(valueOf("[ { \"id\": 1, \"title\": \"Router\" } ]"),
				valueOf("[ { \"id\": 3, \"title\": \"Phone\" } ]")), ticketsIn(externalSystem));
	}

	/// The 2 arrays have the same part and the same values, so the preparation must treat them in the same way.
	@ParameterizedTest(name = "{0}")
	@MethodSource("eachPartOfThePreparation")
	void sendSendsTheSameTextInTheElementFormAndInAnotherArrayWhenTheyHaveTheSamePart(String part, String expected) {
		NodeInput node = aNode("operation", "{ \"tickets\": [ { \"id\": \"ID\", \"x\": " + part + " } ], \"others\": [ "
				+ part + " ] }");

		sendElements(action, withElementForm(node, inPartsOf(100)), withTheValuesOfThePart(new FakeRunValues()),
				elements(withTheValuesOfThePart(ticket(7, "Router"))), FakeRunScriptEngine.returning("[ 5, \"x\" ]"),
				FakeNodeSecrets.withProtectedValue("password", password), results);

		String sent = expected.replace("PASSWORD", password);
		String body = textsAtTheExternalSystem().getFirst();
		assertAll(
				() -> assertTrue(body.contains("\"tickets\":[{\"id\":7,\"x\":" + sent + "}]"),
						"the element form in " + body),
				() -> assertTrue(body.contains("\"others\":[" + sent + "]"), "the other array in " + body));
	}

	private static FakeRunValues withTheValuesOfThePart(FakeRunValues values) {
		return values.withValue("{team}", "blue").withValue(TEAM, "{password}").withValue(NUMBER, 1);
	}

	static Stream<Arguments> eachPartOfThePreparation() {
		return Stream.of(arguments("\"{team} {password} NUMBER\"", "\"blue PASSWORD 1\""),
				arguments("{ \"key\": \"{bearer}\", \"number\": \"NUMBER\" }", "{\"key\":\"Bearer t-1\",\"number\":1}"),
				arguments("\"\\\\{team} NUMBER\"", "\"{team} 1\""), arguments("\"TEAM\"", "\"{password}\""),
				arguments("[ 12345678901234567890123, 1.10, 0, \"NUMBER\" ]", "[12345678901234567890123,1.10,0,1]"),
				arguments("{ \"$oc_expr\": \"concat({team}, ' ', TEAM)\" }", "\"blue {password}\""),
				arguments(scriptOf("return 5;", "{ \"number\": \"NUMBER\" }"), "[5,\"x\"]"));
	}

	/// The value of an item can be a credential, so a later node reads its placeholder.
	@Test
	void sendSendsTheLogin1TimeAndGivesThePlaceholderToALaterNodeWhenTheElementFormHasAnItem() {
		NodeInput node = aNode("operation", "{ \"tickets\": [ { \"id\": \"ID\", \"key\": \"{bearer}\" } ] }");

		send(withElementForm(node, inPartsOf(1)), new FakeRunValues(), ticket(1, "Router"), ticket(2, "Printer"));

		assertEquals(List.of("/login", TICKETS_PATH, TICKETS_PATH), requestsAtTheExternalSystem());
		assertEquals(List.of(valueOf("[ { \"id\": 1, \"key\": \"Bearer t-1\" } ]"),
				valueOf("[ { \"id\": 2, \"key\": \"Bearer t-1\" } ]")), ticketsIn(externalSystem));
		assertEquals(List.of(valueOf("{ \"tickets\": [ { \"id\": 1, \"key\": \"{bearer}\" } ] }"),
				valueOf("{ \"tickets\": [ { \"id\": 2, \"key\": \"{bearer}\" } ] }")),
				results.partsOf("body").stream().map(body -> valueOf(jsonOf(body))).toList());
	}

	@Test
	void sendAsksForAProtectedItemOnlyInTheSendWhenTheElementFormHasItsPlaceholder() {
		NodeInput node = aNode("operation", "{ \"tickets\": [ { \"id\": \"ID\", \"key\": \"{password}\" } ] }");

		NodeResult result = send(withElementForm(node, inPartsOf(1)), new FakeRunValues(), ticket(1, "Router"),
				ticket(2, "Printer"));

		assertTrue(textsAtTheExternalSystem().stream().allMatch(body -> body.contains(password)),
				"an element without the value of the item");
		assertAll(() -> assertFalse(result.toString().contains(password), "the value of the item in the result"),
				() -> assertFalse(results.all().toString().contains(password), "the value of the item for a later node"));
	}

	/// `failed` tells which rounds or requests give no element.
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesWithAnElementForm")
	void prepareGivesTheReferencesOfTheElementFormApartWhenTheBodyHasOtherReferences(String body, Set<String> others,
			Set<String> ofTheElementForm) {
		PreparedNode prepared = preparedOperation(action, withElementForm(aNode("request", body), inPartsOf(100)));

		assertAll(() -> assertEquals(readEach(others), Set.copyOf(prepared.references()), "the other references"),
				() -> assertEquals(readEach(ofTheElementForm), Set.copyOf(prepared.elementReferences()),
						"the references of the element form"));
	}

	static Stream<Arguments> bodiesWithAnElementForm() {
		String created = "{#createCI_1[*].rs.body.$.id}";
		String name = "{#createCI_1[*].rq.body.$.names[*]?}";
		String closed = "{#closeCI_1[*].rs.status}";
		String sent = "{#getTickets_1[*].rs.body.$.id}";
		String sentInEachRound = "{#createCI_1[*][*].rs.body.$.id}";
		String sentInTheFirstRound = "{#createCI_1[0][*].rs.body.$.id}";
		String inEachInnerRound = "{#createPort_1[*][*].rs.body.$.id}";
		String inTheFirstInnerRound = "{#createPort_1[*][0].rs.body.$.id}";
		return Stream.of(
				arguments("{ \"tickets\": [ { \"id\": \"ID\", \"team\": \"TEAM\" } ], \"title\": \"TITLE\" }",
						Set.of(TITLE), Set.of(ID, TEAM)),
				arguments("{ \"tickets\": [ \"ID\" ], \"all\": \"ID\" }", Set.of(ID), Set.of(ID)),
				arguments("{ \"tickets\": [ { \"text\": { \"$oc_expr\": \"concat(TITLE, TEAM)\" }, \"x\": "
						+ scriptOf("return 5;", "{ \"id\": \"ID\" }") + " } ] }", Set.of(), Set.of(ID, TITLE, TEAM)),
				arguments("{ \"tickets\": [ { \"id\": \"" + created + "\", \"name\": \"" + name + "\", \"status\": \""
						+ closed + "\" } ] }", Set.of(),
						Set.of(created, name, closed, "{#createCI_1[*].failed}", "{#closeCI_1[*].failed}")),
				arguments("{ \"tickets\": [ \"" + sent + "\" ] }", Set.of(), Set.of(sent, "{#getTickets_1[*].failed}")),
				arguments("{ \"tickets\": [ \"" + sentInEachRound + "\" ] }", Set.of(),
						Set.of(sentInEachRound, "{#createCI_1[*].failed}")),
				arguments("{ \"tickets\": [ \"" + inEachInnerRound + "\" ] }", Set.of(),
						Set.of(inEachInnerRound, "{#createPort_1[*][*].failed}")),
				arguments("{ \"tickets\": [ \"" + inTheFirstInnerRound + "\" ] }", Set.of(),
						Set.of(inTheFirstInnerRound, "{#createPort_1[*][0].failed}")),
				arguments("{ \"tickets\": [ \"" + sentInTheFirstRound + "\" ] }", Set.of(),
						Set.of(sentInTheFirstRound, "{#createCI_1[0][*].failed}")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "request", "operation" })
	void prepareGivesNoReferenceOfAnElementFormWhenTheListIsAReference(String type) {
		NodeInput node = aNode(type, "{ \"tickets\": \"" + TICKETS + "\", \"title\": [ \"TITLE\" ] }");

		PreparedNode divided = preparedOperation(action, withSplit(node, inPartsOf(100)));
		PreparedNode withoutASplit = preparedOperation(action, node);

		assertAll(() -> assertEquals(List.of(), divided.elementReferences()),
				() -> assertEquals(readEach(Set.of(TICKETS, TITLE)), Set.copyOf(divided.references())),
				() -> assertEquals(List.of(), withoutASplit.elementReferences()));
	}

	@Test
	void prepareGivesNoReferenceOfAnElementFormWhenTheNodeHasNoReference() {
		PreparedNode prepared = preparedOperation(action, aNode("request", "{ \"tickets\": [ 1, 2 ] }"));

		assertEquals(List.of(), prepared.elementReferences());
	}

	private static Set<Object> readEach(Set<String> references) {
		return references.stream().map(RunFixture::read).collect(Collectors.toSet());
	}

	private NodeResult send(NodeInput node, RunValues values, RunValues... elements) {
		return sendElements(action, node, values, elements(elements), FakeRunScriptEngine.returning("null"),
				FakeNodeSecrets.withProtectedValue("password", password), results);
	}

	private NodeResult sendWithoutASourceList(NodeInput node, RunValues values) {
		return sendElements(action, node, values, withoutASourceList(values), FakeRunScriptEngine.returning("null"),
				FakeNodeSecrets.none(), results);
	}

	private static NodeInput aNode(String type, String body) {
		String request = "\"request\": { \"body\": "
				+ body.replace("TITLE", TITLE).replace("TAGS", TAGS).replace("TEAM", TEAM)
					.replace("NUMBER", NUMBER)
					.replace("ID", ID)
				+ " }";
		return type.equals("operation")
				? node("createTickets_1", operationOf("POST", "{url}" + TICKETS_PATH, request),
						NodeConnectorFixture.aConnector(systemUrl()).build())
				: node("createTickets_1", "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + systemUrl()
						+ TICKETS_PATH + "\", " + request + " }");
	}

	private static List<String> requestsAtTheExternalSystem() {
		return externalSystem.findAll(anyRequestedFor(anyUrl())).stream().map(LoggedRequest::getUrl).toList();
	}

	private static List<String> textsAtTheExternalSystem() {
		return externalSystem.findAll(anyRequestedFor(anyUrl()))
			.stream()
			.filter(request -> request.getUrl().equals(TICKETS_PATH))
			.map(LoggedRequest::getBodyAsString)
			.toList();
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

}
