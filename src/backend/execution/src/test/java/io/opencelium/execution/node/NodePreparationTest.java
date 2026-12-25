package io.opencelium.execution.node;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.Pagination;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.placesOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.getOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.prepared;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The preparation of a {@code request} node gives its request the fixed limits of the node type and the size limit of
 * the run. It refuses each part that needs a value of the run, another node type, and a request in which the engine
 * cannot find the fields, so that no incorrect request goes out. A refusal comes before each error of the node. The
 * message of the refusal names the field of the part in the node. It shows no value, because a value can be a
 * credential.
 * <p>
 * An {@code operation} node has the same rules, and its connector accepts only the address of {@value #TICKETS}. The
 * preparation examines its address and each field without a placeholder of an item. The errors of a field with a
 * placeholder come at the send.
 */
class NodePreparationTest {

	private static final String ALIAS = "createTicket_1";

	private static final String NODE = "/draft/nodes/createTicket_1";

	private static final String TICKETS = "https://tickets.example.com:443";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	/** 5 MB are 5,242,880 bytes. */
	@Test
	void prepareGives30SecondsTheTlsCertificateCheckAndTheSizeLimitOfTheRunWhenTheNodeIsARequestNode() {
		PreparedRequestNode prepared = prepared(action, node(ALIAS, """
				{ "type": "request", "method": "GET", "url": "https://tickets.example.com/tickets" }""",
				new PathLimits(5, 5, 1000)));

		assertEquals(new RequestLimits(Duration.ofSeconds(30), true, 5_242_880), prepared.limits());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("partsWithoutAnImplementation")
	void prepareThrowsIllegalArgumentExceptionWithTheFieldAndNoValueWhenTheActionCannotSendAPart(String part,
			String field, String json) {
		assertRefusal(field, json);
	}

	/** Each argument: the part, its field in the node, and the node. Each node has only 1 such part. */
	static Stream<Arguments> partsWithoutAnImplementation() {
		return Stream.of(
				arguments("a node type that sends no request", "type", """
						{ "type": "loop", "list": "hidden4711" }"""),
				arguments("an operation node without its connector", "connector", """
						{ "type": "operation", "connector": "hidden4711", "operation": "createTicket", "method": "POST",
						  "url": "https://hidden4711.example.com/tickets" }"""),
				arguments("a reference in the URL", "url",
						getOf("https://tickets.example.com/{#createCI_1.rs.body.$.hidden4711}")),
				arguments("an escaped reference in the URL", "url",
						getOf("https://tickets.example.com/{##hidden4711}")),
				arguments("a path parameter without a value", "request.path",
						getOf("https://tickets.example.com/tickets/:hidden4711")),
				arguments("a request that is no object", "request", postWith("""
						"request": "hidden4711\"""")),
				arguments("a reference in contentType", "contentType", postWith("""
						"contentType": "{#global.hidden4711}", "request": { "body": { "subject": "Router" } }""")),
				arguments("a secret global variable in a header", "request.header", withHeader("""
						"Authorization": "Bearer {#global.hidden4711}\"""")),
				arguments("an expression in a header", "request.header", withHeader("""
						"X-Team": { "$oc_expr": "{#global.hidden4711}" }""")),
				arguments("an escaped reference in a header", "request.header", withHeader("""
						"X-Team": "{##hidden4711}\"""")),
				arguments("a reference in the body", "request.body", postWith("""
						"request": { "body": { "ticket": { "tags": [ "new", "CI {#global.hidden4711}" ] } } }""")),
				arguments("an expression in the body", "request.body", postWith("""
						"request": { "body": { "tags": [ { "$oc_expr": "'hidden4711'" } ] } }""")),
				arguments("an unknown marker in the body", "request.body", postWith("""
						"request": { "body": { "subject": { "$oc_other": "hidden4711" } } }""")),
				arguments("an escaped reference in the body", "request.body", postWith("""
						"request": { "body": { "note": "Use {##hidden4711}" } }""")));
	}

	/** Each node also has the method {@code TRACE}, which is an error of its own. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("partsNextToAnIncorrectMethod")
	void prepareThrowsIllegalArgumentExceptionAndGivesNoErrorWhenANodeWithAnErrorHasAPartThatTheActionCannotSend(
			String part, String field, String json) {
		assertRefusal(field, json);
	}

	/** Each argument: the part, its field in the node, and the node. */
	static Stream<Arguments> partsNextToAnIncorrectMethod() {
		return Stream.of(
				arguments("a reference in the URL", "url",
						traceOf("https://tickets.example.com/tickets/{#createCI_1.rs.body.$.hidden4711}", "{}")),
				arguments("a path parameter without a value", "request.path",
						traceOf("https://tickets.example.com/tickets/:hidden4711", "{}")),
				arguments("a path parameter that the URL does not name", "request.path",
						traceOf("https://tickets.example.com/tickets/:ticketId", """
								{ "path": { "ticketId": 7, "id": "hidden4711" } }""")),
				arguments("a full path that is a text", "request.path", traceWith("\"path\": \"hidden4711\"")),
				arguments("a reference in a path parameter", "request.path",
						traceOf("https://tickets.example.com/tickets/:ticketId", """
								{ "path": { "ticketId": "{#createCI_1.rs.body.$.hidden4711}" } }""")),
				arguments("an expression in a path parameter", "request.path",
						traceOf("https://tickets.example.com/tickets/:ticketId", """
								{ "path": { "ticketId": { "$oc_expr": "'hidden4711'" } } }""")),
				arguments("a full query that is a list", "request.query", traceWith("\"query\": [ \"hidden4711\" ]")),
				arguments("a full query that is an expression", "request.query",
						traceWith("\"query\": { \"$oc_expr\": \"'hidden4711'\" }")),
				arguments("a reference in a query parameter", "request.query",
						traceWith("\"query\": { \"state\": \"{#global.hidden4711}\" }")),
				arguments("an escaped reference in a query parameter", "request.query",
						traceWith("\"query\": { \"state\": \"{##hidden4711}\" }")),
				arguments("a reference in the list of a query parameter", "request.query",
						traceWith("\"query\": { \"tag\": [ \"blue\", \"{#global.hidden4711}\" ] }")),
				arguments("an expression in a query parameter", "request.query",
						traceWith("\"query\": { \"state\": { \"$oc_expr\": \"'hidden4711'\" } }")),
				arguments("an unknown marker in a query parameter", "request.query",
						traceWith("\"query\": { \"state\": { \"$oc_other\": \"hidden4711\" } }")),
				arguments("a full header that is null", "request.header", traceWith("\"header\": null")),
				arguments("a reference in a header", "request.header",
						traceWith("\"header\": { \"X-Team\": \"{#global.hidden4711}\" }")),
				arguments("an unknown marker in a header", "request.header",
						traceWith("\"header\": { \"X-Team\": { \"$oc_other\": \"hidden4711\" } }")),
				arguments("a reference in a form", "request.body", traceWith("""
						"header": { "Content-Type": "application/x-www-form-urlencoded" },
						"body": { "tags": [ "blue", "{#global.hidden4711}" ] }""")),
				arguments("an expression in place of a full form", "request.body", traceWith("""
						"header": { "Content-Type": "application/x-www-form-urlencoded" },
						"body": { "$oc_expr": "{#global.hidden4711}" }""")),
				arguments("a reference in a text body", "request.body", traceWith("""
						"header": { "Content-Type": "text/plain" }, "body": "Ticket {#global.hidden4711}\"""")),
				arguments("a reference in an XML body", "request.body", traceWith("""
						"header": { "Content-Type": "application/xml" }, "body": { "id": "{#global.hidden4711}" }""")));
	}

	/** Each node also has the method {@code TRACE}, and a placeholder of an item next to the part. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("partsOfAnOperationNode")
	void prepareThrowsIllegalArgumentExceptionWithTheFieldAndNoValueWhenAnOperationNodeHasAPartThatNeedsTheRun(
			String part, String field, String url, String fields) {
		assertRefusal(field, node(ALIAS, operationOf("TRACE", url, fields), aConnector().build()));
	}

	/** Each argument: the part, its field in the node, the URL, and the other fields of the node. */
	static Stream<Arguments> partsOfAnOperationNode() {
		return Stream.of(
				arguments("a reference in the URL", "url", "{url}/{#createCI_1.rs.body.$.hidden4711}",
						"\"request\": {}"),
				arguments("an escaped reference in the URL", "url", "{url}/{##hidden4711}", "\"request\": {}"),
				arguments("a reference in contentType", "contentType", "{url}/tickets", """
						"contentType": "{team}/{#global.hidden4711}", "request": { "body": 1 }"""),
				arguments("a path parameter without a value", "request.path", "{url}/:hidden4711",
						"\"request\": {}"),
				arguments("a path parameter that is only in a placeholder", "request.path", "{url}/{tenant:id}", """
						"request": { "path": { "id": "hidden4711" } }"""),
				arguments("a reference in a path parameter", "request.path", "{url}/:id", """
						"request": { "path": { "id": "{team} {#global.hidden4711}" } }"""),
				arguments("an expression in a query parameter", "request.query", "{url}/tickets", """
						"request": { "query": { "state": [ "{team}", { "$oc_expr": "'hidden4711'" } ] } }"""),
				arguments("a secret global variable in a header", "request.header", "{url}/tickets", """
						"request": { "header": { "X-Key": "{team} {#global.hidden4711}" } }"""),
				arguments("an escaped reference in the body", "request.body", "{url}/tickets", """
						"request": { "body": { "notes": [ "{team} {##hidden4711}" ] } }"""),
				arguments("an unknown marker in the body", "request.body", "{url}/tickets", """
						"request": { "body": { "team": "{team}", "note": { "$oc_other": "hidden4711" } } }"""));
	}

	/** The node gives no start value, and these paging kinds need none. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("paginationsWithoutAStartValue")
	void prepareGivesThePreparedNodeWhenThePagesGiveTheNextValue(String kind, Pagination pagination) {
		assertInstanceOf(PreparedNode.class, action
			.prepare(node(ALIAS, operationOf("{url}/tickets"), aConnector().withPagination(pagination).build())));
	}

	/** Each argument: the paging kind and the pagination. */
	static Stream<Arguments> paginationsWithoutAStartValue() {
		return Stream.of(
				arguments("cursor",
						new Pagination("cursor", "after", null, null, "body.$.next", "body.$.items", null, null)),
				arguments("link", new Pagination("link", null, null, null, "body.$.next", "body.$.items", null, null)));
	}

	/** With such a pagination, the list would end after its first page, and the node would give no error. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incompletePaginations")
	void prepareThrowsIllegalArgumentExceptionWithTheFieldOperationWhenThePaginationIsIncomplete(String description,
			Pagination pagination) {
		assertRefusal("operation",
				node(ALIAS, operationOf("{url}/hidden4711"), aConnector().withPagination(pagination).build()));
	}

	/** Each argument: a description and the pagination. */
	static Stream<Arguments> incompletePaginations() {
		return Stream.of(
				arguments("a cursor without the path of the next value",
						new Pagination("cursor", "after", null, null, null, "body.$.items", null, null)),
				arguments("a cursor without a target",
						new Pagination("cursor", null, null, null, "body.$.next", "body.$.items", null, null)),
				arguments("a link without the path of the next value",
						new Pagination("link", null, null, null, null, "body.$.items", null, null)),
				arguments("an unknown paging kind",
						new Pagination("hidden4711", "after", null, null, "body.$.next", "body.$.items", null, null)));
	}

	@Test
	void prepareGivesTheAliasAndThePathOfTheNodeWhenTheNodeIsAnOperationNode() {
		PreparedNode prepared = preparedOperation(action,
				node(ALIAS, operationOf("{url}/tickets"), aConnector().build()));

		assertAll(() -> assertEquals("createTicket_1", prepared.alias()),
				() -> assertEquals("/draft/nodes/createTicket_1", prepared.path()));
	}

	/** Each field of the node is fixed, and each one is incorrect. */
	@Test
	void prepareGivesTheErrorsInTheOrderOfTheRequestWhenEachFieldOfAnOperationNodeIsIncorrect() {
		NodePreparationResult result = action.prepare(node(ALIAS, operationOf("TRACE",
				"https://ada@tickets.example.com/tickets/:id", """
						"contentType": "application/x-www-form-urlencoded; note=\\"€\\"",
						"request": { "path": { "id": ".." }, "query": { "filter": {} }, "header": { "X-Team": [] },
						             "body": { "tags": [ [ "blue" ] ] } }"""),
				aConnector().build()));

		assertEquals(List.of(NODE + "/method INCORRECT_VALUE", NODE + "/url INCORRECT_VALUE",
				NODE + "/contentType INCORRECT_VALUE", NODE + "/request/path/id INCORRECT_VALUE",
				NODE + "/request/query/filter WRONG_TYPE", NODE + "/request/header/X-Team WRONG_TYPE",
				NODE + "/request/body/tags WRONG_TYPE"), placesOf(result));
	}

	/** The item {@code room} has no value, so the path parameter {@code room} is empty at the send. */
	@Test
	void prepareGivesOnlyTheErrorOfTheFixedFieldWhenAFieldWithAPlaceholderIsIncorrectToo() {
		NodePreparationResult result = action.prepare(node(ALIAS, operationOf("GET", "{url}/:room/:id", """
				"request": { "path": { "room": "{room}", "id": "" } }"""), aConnector().build()));

		assertOnlyError(NODE + "/request/path/id", NodeErrorCode.INCORRECT_VALUE, result);
	}

	/** Such a brace is a part of the text, so the field is fixed. */
	@ParameterizedTest(name = "[{0}]")
	@ValueSource(strings = { "{hidden4711}\r\nX-Admin: 1", "{team hidden4711}\r\n", "{team\r\n", "\\{hidden4711}\r\n" })
	void prepareGivesTheErrorOfTheHeaderWhenTheBracesOfItsValueNameNoItem(String value) {
		NodePreparationResult result = action.prepare(node(ALIAS, operationOf("GET", "{url}/tickets",
				"\"request\": { \"header\": { \"X-Team\": " + jsonOf(value) + " } }"), aConnector().build()));

		assertOnlyError(NODE + "/request/header/X-Team", NodeErrorCode.INCORRECT_VALUE, result);
	}

	/** Placeholders are only in the values, so the braces are a part of the method, of the names and of the texts. */
	@Test
	void prepareGivesTheErrorsOfTheMethodAndOfTheHeaderNameWhenTheyHaveAPlaceholder() {
		NodePreparationResult result = action.prepare(node(ALIAS, operationOf("{team}", "{url}/tickets", """
				"request": { "header": { "X-{team}": "new" } }"""), aConnector().build()));

		assertEquals(List.of(NODE + "/method INCORRECT_VALUE", NODE + "/request/header/X-{team} INCORRECT_VALUE"),
				placesOf(result));
	}

	/** The connector of {@link NodeConnectorFixture} for a system that no test reaches: the preparation sends nothing. */
	private static NodeConnectorFixture aConnector() {
		return NodeConnectorFixture.aConnector(TICKETS);
	}

	/** Asserts that the preparation refuses the {@code request} node with the field. */
	private void assertRefusal(String field, String json) {
		assertRefusal(field, node(ALIAS, json));
	}

	/** Asserts that the preparation refuses the node with the field, and that the exception shows no value. */
	private void assertRefusal(String field, NodeInput node) {
		IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class, () -> action.prepare(node));

		assertAll(
				() -> assertEquals("The engine cannot send the field " + field + " of the node createTicket_1.",
						refusal.getMessage()),
				() -> assertFalse(withItsCauses(refusal).contains(HIDDEN), "a value of the node in the exception"));
	}

	/** @param header the name and the value of 1 header, as JSON */
	private static String withHeader(String header) {
		return postWith("\"request\": { \"header\": { " + header + " } }");
	}

	/** @param parts the parts of the field {@code request}, as JSON */
	private static String traceWith(String parts) {
		return traceOf("https://tickets.example.com/tickets", "{ " + parts + " }");
	}

	/** @param request the field {@code request}, as JSON */
	private static String traceOf(String url, String request) {
		return "{ \"type\": \"request\", \"method\": \"TRACE\", \"url\": \"" + url + "\", \"request\": " + request + " }";
	}

	/** A log line can show the input of the preparation. */
	@Test
	void nodeInputToStringShowsNoUrlNoHeaderAndNoBody() {
		String text = node(ALIAS, """
				{ "type": "request", "method": "POST", "url": "https://tickets.example.com/hidden-path",
				  "request": { "header": { "X-Team": "hidden-header" }, "body": { "subject": "hidden-body" } } }""")
			.toString();

		assertAll(() -> assertFalse(text.contains("hidden-path"), "the URL in " + text),
				() -> assertFalse(text.contains("hidden-header"), "the header in " + text),
				() -> assertFalse(text.contains("hidden-body"), "the body in " + text));
	}

	/** A log line can show the connector, and a public value can also be confidential, for example an internal URL. */
	@Test
	void nodeConnectorToStringShowsNoValueOfAnItem() {
		String text = aConnector().withPublicItem("team", "hidden-team")
			.withPrivateItem("greeting", "hidden-greeting")
			.build()
			.toString();

		assertAll(() -> assertFalse(text.contains("hidden-team"), "a public value in " + text),
				() -> assertFalse(text.contains("tickets.example.com"), "the public URL in " + text),
				() -> assertFalse(text.contains("hidden-greeting"), "the text of a computed item in " + text));
	}

	/** The class and the message of the exception and of each of its causes, as a log shows them. */
	private static String withItsCauses(Throwable failure) {
		StringWriter text = new StringWriter();
		failure.printStackTrace(new PrintWriter(text, true));
		return text.toString();
	}

}
