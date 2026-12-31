package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.RunStart;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.RequestFixture;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.fixture.ElementFixture.noElementForm;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.getOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A prepared node gives each reference in its fields and in their expressions. The run makes the list of its readers
 * from them, and it keeps only the values of this list. So a run that starts with these references has an answer for each
 * question of the fill.
 * <p>
 * The order and the number of equal references are free, so the tests compare sets.
 */
class NodeReferencesTest {

	private static final String ALIAS = "updateTicket_1";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldsWithReferences")
	void referencesGivesEachReferenceOfTheFieldWhenTheFieldHasSome(String field, String json, Set<String> expected) {
		assertReferences(expected, preparedOperation(action, node(ALIAS, json)));
	}

	/** Each argument: the field, the node, and the text of each reference in it. */
	static Stream<Arguments> fieldsWithReferences() {
		return Stream.of(
				arguments("the URL", getOf("{#global.url}/tickets/{#loop_1.item.$.id}"),
						Set.of("{#global.url}", "{#loop_1.item.$.id}")),
				arguments("contentType", postWith("""
						"contentType": "{#getTicket_1.rs.header.$.Content-Type}", "request": { "body": "new" }"""),
						Set.of("{#getTicket_1.rs.header.$.Content-Type}")),
				arguments("a path parameter", """
						{ "type": "request", "method": "GET", "url": "https://tickets.example.com/tickets/:ticketId",
						  "request": { "path": { "ticketId": "{#getTicket_1.rs.body.$.id}" } } }""",
						Set.of("{#getTicket_1.rs.body.$.id}")),
				arguments("a query parameter and an element of its list", postWith("""
						"request": { "query": { "state": "{#webhook.query.$.state?}",
						                        "tag": [ "blue", "T{#loop_1.index}" ] } }"""),
						Set.of("{#webhook.query.$.state?}", "{#loop_1.index}")),
				arguments("a header with 2 references", postWith("""
						"request": { "header": { "X-Note": "{#loop_1.index}: {#getTicket_1.rs.status}" } }"""),
						Set.of("{#loop_1.index}", "{#getTicket_1.rs.status}")),
				arguments("the full body", postWith("\"request\": { \"body\": \"{#getTicket_1.rs.body.$}\" }"),
						Set.of("{#getTicket_1.rs.body.$}")),
				arguments("the body at each depth", postWith("""
						"request": { "body": { "ticket": { "ids": [ 7, "{#getTicket_1.rs.body.$.id}" ],
						                                   "note": "CI {#createCI_1.rq.body.$.name}" } } }"""),
						Set.of("{#getTicket_1.rs.body.$.id}", "{#createCI_1.rq.body.$.name}")));
	}

	/** The calculation does not read the right side of the second expression, but a run must know it at its start. */
	@Test
	void referencesGivesEachReferenceOfTheExpressionsWhenTheFieldsHaveSome() {
		PreparedNode prepared = preparedOperation(action, node(ALIAS, postWith("""
				"request": { "query": { "state": { "$oc_expr": "lower({#getTicket_1.rs.body.$.state})" } },
				             "header": { "X-Open": { "$oc_expr": "false && {#global.open}" } },
				             "body": { "CI": { "$oc_expr": "{#getCI_1.rs.body.$.id?} orElse {#loop_1.item.$.id}" } } }""")));

		assertReferences(Set.of("{#getTicket_1.rs.body.$.state}", "{#global.open}", "{#getCI_1.rs.body.$.id?}",
				"{#loop_1.item.$.id}"), prepared);
	}

	@Test
	void referencesGivesTheReferencesAndNoPlaceholderWhenTheNodeIsAnOperationNode() {
		PreparedNode prepared = preparedOperation(action, node(ALIAS, operationOf("POST", "{url}/{#global.version}", """
				"request": { "header": { "X-Team": "{team} {#loop_1.index}" },
				             "body": { "note": { "$oc_expr": "concat({team}, {#getTicket_1.rs.body.$.id})" } } }"""),
				NodeConnectorFixture.aConnector("https://tickets.example.com:443").build()));

		assertReferences(Set.of("{#global.version}", "{#loop_1.index}", "{#getTicket_1.rs.body.$.id}"), prepared);
	}

	/** An escape and a quoted text of an expression are texts, and the name of a body field is no value. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"note\": \"Router 7\" }", "{ \"note\": \"Use {##global.limit}\" }",
			"{ \"note\": { \"$oc_expr\": \"'{#global.limit}'\" } }", "{ \"{#global.limit}\": 7 }" })
	void referencesGivesNoneWhenATextOnlyHasTheFormOfAReference(String body) {
		assertEquals(List.of(),
				preparedOperation(action, node(ALIAS, postWith("\"request\": { \"body\": " + body + " }"))).references());
	}

	/** The execution data refuse a question with a reference that the start of the run did not name. */
	@Test
	void fillGetsEachValueFromTheRunWhenTheRunStartsWithTheReferencesOfThePreparedNode() {
		PreparedNode prepared = preparedOperation(action, node(ALIAS, postWith("""
				"contentType": "{#getTicket_1.rs.header.$.Content-Type}",
				"request": { "query": { "state": "{#getTicket_1.rs.body.$.state?}" },
				             "body": { "CI": "{#getTicket_1.rs.body.$.id}",
				                       "limit": { "$oc_expr": "{#global.limit} == '100'" } } }""")));
		RunStart start = new RunStart(RunFixture.DEFAULT_LIMITS, List.of(new Step("getTicket_1"), new Step(ALIAS)),
				Map.of(ALIAS, prepared.references()), Map.of(), Optional.empty(), Map.of("limit", 100), Map.of(),
				Map.of());
		try (ExecutionData data = new ExecutionData(EVALUATION_THREADS, start)) {
			data.nodeEnded("getTicket_1", List.of(), RequestFixture.request("{}"),
					ResponseFixture.json("{ \"id\": 4711, \"state\": \"new\" }"));

			FilledRequestNode filled = assertInstanceOf(FilledRequestNode.class,
					action.fill(prepared, List.of(), data.viewOf(ALIAS, List.of()), noElementForm(), Optional.empty()));

			assertEquals("https://tickets.example.com/tickets?state=new", filled.request().uri().toString());
			assertEquals(valueOf("{ \"CI\": 4711, \"limit\": true }"), valueOf(filled.request().body()));
		}
	}

	/** @param expected the text of each reference */
	private static void assertReferences(Set<String> expected, PreparedNode prepared) {
		assertEquals(expected.stream().map(RunFixture::read).collect(Collectors.toSet()),
				Set.copyOf(prepared.references()));
	}

}
