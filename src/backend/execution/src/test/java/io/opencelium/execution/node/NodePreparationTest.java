package io.opencelium.execution.node;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestLimits;

import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.getOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.prepared;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The preparation of a {@code request} node gives its request the fixed limits of the node type and the size limit of
 * the run. It refuses each part that needs a value of the run, another node type, and a request in which the engine
 * cannot find the fields, so that no incorrect request goes out. A refusal comes before each error of the node. The
 * message of the refusal names the field of the part in the node. It shows no value, because a value can be a
 * credential.
 */
class NodePreparationTest {

	private static final String ALIAS = "createTicket_1";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = new NodeAction(new RequestClient(EVALUATION_THREADS));

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	/** 5 MB are 5,242,880 bytes. */
	@Test
	void prepareGives30SecondsTheTlsCertificateCheckAndTheSizeLimitOfTheRunWhenTheNodeIsARequestNode() {
		PreparedNode prepared = prepared(action, node(ALIAS, """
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
				arguments("an operation node", "type", """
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

	/** Asserts that the preparation refuses the node with the field, and that the exception shows no value. */
	private void assertRefusal(String field, String json) {
		IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
				() -> action.prepare(node(ALIAS, json)));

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

	/** The class and the message of the exception and of each of its causes, as a log shows them. */
	private static String withItsCauses(Throwable failure) {
		StringWriter text = new StringWriter();
		failure.printStackTrace(new PrintWriter(text, true));
		return text.toString();
	}

}
