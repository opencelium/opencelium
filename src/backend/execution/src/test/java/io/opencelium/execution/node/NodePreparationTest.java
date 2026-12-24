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

import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The preparation of a {@code request} node gives its request the fixed limits of the node type and the size limit of
 * the run. It refuses each part of a node that the action cannot send, so that no incorrect request goes out. The
 * message of the refusal names the field of the part in the node. It shows no value, because a value can be a
 * credential.
 */
class NodePreparationTest {

	private static final String ALIAS = "createTicket_1";

	/** A part of the values of the refused nodes. */
	private static final String HIDDEN = "hidden4711";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = new NodeAction(new RequestClient(EVALUATION_THREADS));

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	/** 5 MB are 5,242,880 bytes. */
	@Test
	void prepareGives30SecondsTheTlsCertificateCheckAndTheSizeLimitOfTheRunWhenTheNodeIsARequestNode() {
		PreparedNode prepared = action.prepare(node(ALIAS, """
				{ "type": "request", "method": "GET", "url": "https://tickets.example.com/tickets" }""",
				new PathLimits(5, 5, 1000)));

		assertEquals(new RequestLimits(Duration.ofSeconds(30), true, 5_242_880), prepared.limits());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("partsWithoutAnImplementation")
	void prepareThrowsIllegalArgumentExceptionWithTheFieldAndNoValueWhenTheActionCannotSendAPart(String part,
			String field, String json) {
		IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
				() -> action.prepare(node(ALIAS, json)));

		assertAll(part,
				() -> assertEquals("The engine cannot send the field " + field + " of the node createTicket_1.",
						refusal.getMessage()),
				() -> assertFalse(withItsCauses(refusal).contains(HIDDEN), "a value of the node in the exception"));
	}

	/** Each argument: the part, its field in the node, and the node. Each node has only 1 such part. */
	static Stream<Arguments> partsWithoutAnImplementation() {
		return Stream.of(
				arguments("an operation node", "type", """
						{ "type": "operation", "connector": "hidden4711", "operation": "createTicket", "method": "POST",
						  "url": "https://hidden4711.example.com/tickets" }"""),
				arguments("the method PROPFIND", "method", """
						{ "type": "request", "method": "PROPFIND", "url": "https://tickets.example.com/hidden4711" }"""),
				arguments("the method get in lower case", "method", """
						{ "type": "request", "method": "get", "url": "https://tickets.example.com/hidden4711" }"""),
				arguments("a URL without a scheme and a host", "url", withUrl("/tickets/hidden4711")),
				arguments("a URL with the scheme ftp", "url", withUrl("ftp://tickets.example.com/hidden4711")),
				arguments("a space in the URL", "url", withUrl("https://tickets.example.com/hidden4711 b")),
				arguments("a character outside ASCII in the URL", "url",
						withUrl("https://tickets.example.com/hidden4711-ä")),
				arguments("a username and a password in the URL", "url",
						withUrl("https://ada:hidden4711@tickets.example.com/tickets")),
				arguments("a reference in the URL", "url",
						withUrl("https://tickets.example.com/{#createCI_1.rs.body.$.hidden4711}")),
				arguments("an escaped reference in the URL", "url",
						withUrl("https://tickets.example.com/{##hidden4711}")),
				arguments("a path parameter", "request.path", """
						{ "type": "request", "method": "GET", "url": "https://tickets.example.com/tickets/:ticketId",
						  "request": { "path": { "ticketId": "hidden4711" } } }"""),
				arguments("a path parameter without a value", "request.path",
						withUrl("https://tickets.example.com/tickets/:hidden4711")),
				arguments("a query parameter", "request.query", with("""
						"request": { "query": { "state": "hidden4711" } }""")),
				arguments("a request that is no object", "request", with("""
						"request": "hidden4711\"""")),
				arguments("a reference in contentType", "contentType", with("""
						"contentType": "{#global.hidden4711}", "request": { "body": { "subject": "Router" } }""")),
				arguments("a character outside ISO-8859-1 in contentType", "contentType", with("""
						"contentType": "application/json; profile=\\"hidden4711 €\\"",
						"request": { "body": { "subject": "Router" } }""")),
				arguments("an unknown charset in contentType", "contentType", with("""
						"contentType": "application/json; charset=hidden4711", "request": { "body": { "id": 1 } }""")),
				arguments("a very long media type in contentType", "contentType", with("""
						"contentType": "application/json; profile=hidden4711%s", "request": { "body": { "id": 1 } }"""
					.formatted("a".repeat(1000)))),
				arguments("a header Content-Type without a subtype", "request.header", with("""
						"request": { "header": { "Content-Type": "hidden4711" }, "body": { "id": 1 } }""")),
				arguments("a secret global variable in a header", "request.header", withHeader("""
						"Authorization": "Bearer {#global.hidden4711}\"""")),
				arguments("an expression in a header", "request.header", withHeader("""
						"X-Team": { "$oc_expr": "{#global.hidden4711}" }""")),
				arguments("an escaped reference in a header", "request.header", withHeader("""
						"X-Team": "{##hidden4711}\"""")),
				arguments("a header name that is no token of HTTP", "request.header", withHeader("""
						"X Team": "hidden4711\"""")),
				arguments("a header with a number", "request.header", withHeader("""
						"X-Team": 4711""")),
				arguments("a header with null", "request.header", withHeader("""
						"X-Team": null""")),
				arguments("a header with a list", "request.header", withHeader("""
						"X-Team": [ "hidden4711" ]""")),
				arguments("2 headers whose names differ only in the case", "request.header", withHeader("""
						"X-Team": "blue", "x-team": "hidden4711\"""")),
				arguments("a line break in a header", "request.header", withHeader("""
						"X-Team": "7\\r\\nX-Admin: hidden4711\"""")),
				arguments("a control character outside ASCII in a header", "request.header", withHeader("""
						"X-Team": "hidden4711\\u0085\"""")),
				arguments("a character outside ISO-8859-1 in a header", "request.header", withHeader("""
						"X-Team": "hidden4711 €\"""")),
				arguments("a reference in the body", "request.body", with("""
						"request": { "body": { "ticket": { "tags": [ "new", "CI {#global.hidden4711}" ] } } }""")),
				arguments("an expression in the body", "request.body", with("""
						"request": { "body": { "tags": [ { "$oc_expr": "'hidden4711'" } ] } }""")),
				arguments("an unknown marker in the body", "request.body", with("""
						"request": { "body": { "subject": { "$oc_other": "hidden4711" } } }""")),
				arguments("an escaped reference in the body", "request.body", with("""
						"request": { "body": { "note": "Use {##hidden4711}" } }""")),
				arguments("a form body", "request.body", with("""
						"contentType": "application/x-www-form-urlencoded",
						"request": { "body": { "subject": "hidden4711" } }""")),
				arguments("a form body with the format from the header", "request.body", with("""
						"request": { "header": { "content-type": "application/x-www-form-urlencoded" },
						             "body": { "subject": "hidden4711" } }""")),
				arguments("a form body with a JSON media type in the header", "request.body", with("""
						"contentType": "application/x-www-form-urlencoded",
						"request": { "header": { "Content-Type": "application/json" },
						             "body": { "subject": "hidden4711" } }""")),
				arguments("a text body", "request.body", with("""
						"contentType": "text/plain", "request": { "body": "hidden4711" }""")),
				arguments("an XML body", "request.body", with("""
						"contentType": "application/xml", "request": { "body": { "subject": "hidden4711" } }""")),
				arguments("a multipart body", "request.body", with("""
						"contentType": "multipart/form-data", "request": { "body": { "subject": "hidden4711" } }""")));
	}

	/** @param fields the other fields of the node */
	private static String with(String fields) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"https://tickets.example.com/tickets\", "
				+ fields + " }";
	}

	/** @param header the name and the value of 1 header, as JSON */
	private static String withHeader(String header) {
		return with("\"request\": { \"header\": { " + header + " } }");
	}

	private static String withUrl(String url) {
		return "{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"" + url + "\" }";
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
