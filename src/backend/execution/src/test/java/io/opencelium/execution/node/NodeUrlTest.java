package io.opencelium.execution.node;

import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.path.EvaluationThreads;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.getOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.prepared;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The URL of a {@code request} node with its path parameters and its query parameters. In the URL, only a character that
 * a URL does not permit is encoded. The value of a path parameter is encoded as 1 part of the path, and the name and the
 * value of a query parameter are encoded too, so no value changes another part of the URL. A {@code request} node has no
 * connector, so <code>{name}</code> is plain text.
 */
class NodeUrlTest {

	private static final String ALIAS = "createTicket_1";

	private static final String NODE = "/draft/nodes/createTicket_1";

	private static final String TICKETS = "https://tickets.example.com/tickets";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("urls")
	void prepareEncodesOnlyTheCharactersThatAUrlDoesNotPermitWhenTheUrlIsFixed(String description, String url,
			String expected) {
		assertEquals(expected, urlOf(getOf(url)));
	}

	/** Each argument: a description, the URL as typed, and the URL of the request. */
	static Stream<Arguments> urls() {
		return Stream.of(arguments("a space", TICKETS + "/Router 7?name=A 7", TICKETS + "/Router%207?name=A%207"),
				arguments("a character outside ASCII", TICKETS + "/Störung/🚀", TICKETS + "/St%C3%B6rung/%F0%9F%9A%80"),
				arguments("a name in braces", TICKETS + "/{team}?state={state}",
						TICKETS + "/%7Bteam%7D?state=%7Bstate%7D"),
				arguments("square brackets and a vertical bar", TICKETS + "/a[1]?filter[state]=new|open",
						TICKETS + "/a%5B1%5D?filter%5Bstate%5D=new%7Copen"),
				arguments("the other characters of ASCII that are not permitted", TICKETS + "/\"<a>^`\\b",
						TICKETS + "/%22%3Ca%3E%5E%60%5Cb"),
				arguments("a line break", TICKETS + "/7\r\nX-Admin: 1", TICKETS + "/7%0D%0AX-Admin:%201"),
				arguments("a percent sign without 2 hexadecimal digits", TICKETS + "/100%/50%2/%zz?done=7%",
						TICKETS + "/100%25/50%252/%25zz?done=7%25"),
				arguments("an encoded character next to a space", TICKETS + "/A%2F7/Router%20 7/%c3%a4",
						TICKETS + "/A%2F7/Router%20%207/%c3%a4"),
				arguments("the permitted characters next to a space", TICKETS + "/a-._~!$&'()*+,;=:@b c?x=/?:@!$'()*,;",
						TICKETS + "/a-._~!$&'()*+,;=:@b%20c?x=/?:@!$'()*,;"),
				arguments("half of a surrogate pair, which is no question mark", TICKETS + "/a\uD83Db/7", TICKETS + "/a%3Fb/7"),
				arguments("an escaped colon and an escaped brace", TICKETS + "/7\\:close/\\{team}?at=12\\:30",
						TICKETS + "/7:close/%7Bteam%7D?at=12:30"),
				arguments("an escaped colon before the port", "https://tickets.example.com\\:8443/tickets",
						"https://tickets.example.com:8443/tickets"),
				arguments("the square brackets of an IPv6 address", "https://[::1]:8443/Router 7",
						"https://[::1]:8443/Router%207"));
	}

	/** Such a character before the path can hide the host, so it is not encoded there. */
	@ParameterizedTest(name = "[{0}]")
	@ValueSource(strings = { "", "/tickets/hidden4711", "tickets.example.com/hidden4711",
			"ftp://tickets.example.com/hidden4711", "https:///hidden4711", "https://{host}/hidden4711",
			"https://tickets example.com/hidden4711", "https://tickets.example.com:port/hidden4711",
			"https://tickets.example.com:70000/hidden4711",
			"https://hidden4711.example.com\\@tickets.example.com/tickets" })
	void prepareGivesNoAddressWhenTheUrlHasNoSchemeOfHttpNoHostOrNoCorrectPort(String url) {
		assertOnlyError(NODE + "/url", NodeErrorCode.NO_ADDRESS, action.prepare(node(ALIAS, getOf(url))));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://ada:hidden4711@tickets.example.com/tickets",
			"https://hidden4711@tickets.example.com/tickets", "https://ada\\:hidden4711@tickets.example.com/tickets" })
	void prepareGivesIncorrectValueWhenTheUrlHasAUsernameOrAPassword(String url) {
		assertOnlyError(NODE + "/url", NodeErrorCode.INCORRECT_VALUE, action.prepare(node(ALIAS, getOf(url))));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("pathValues")
	void prepareEncodesTheValueAs1PartOfThePathWhenTheNodeHasAPathParameter(String value, String expected) {
		String url = urlOf(getWith(TICKETS + "/:ticketId/close", "{ \"path\": { \"ticketId\": " + value + " } }"));

		assertEquals(TICKETS + "/" + expected + "/close", url);
	}

	/** Each argument: the value as JSON, and its part of the path. */
	static Stream<Arguments> pathValues() {
		return Stream.of(arguments("\"a/b\"", "a%2Fb"), arguments("\"../admin\"", "..%2Fadmin"),
				arguments("\"Router 7\"", "Router%207"), arguments("\"100%\"", "100%25"),
				arguments("\"a%2Fb\"", "a%252Fb"), arguments("\"a?b#c\"", "a%3Fb%23c"),
				arguments("\"a\\\\b\"", "a%5Cb"), arguments("\"Störung\"", "St%C3%B6rung"),
				arguments("\"{team}\"", "%7Bteam%7D"), arguments("4711", "4711"), arguments("12.50", "12.50"),
				arguments("1E3", "1000"), arguments("1E-3", "0.001"), arguments("1E-7", "0.0000001"),
				arguments("1E999", "1" + "0".repeat(999)), arguments("true", "true"), arguments("false", "false"));
	}

	/** The paths are compared after their decoding. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("pathsWithNames")
	void prepareGivesEachNameOfThePathItsValueAndReadsNoNameInAValue(String path, String values, String expected) {
		NodeInput node = node(ALIAS, getWith(TICKETS + path, "{ \"path\": " + values + " }"));

		assertEquals("/tickets" + expected, prepared(action, node).request().uri().getPath());
	}

	/** Each argument: the path after {@code /tickets}, the path parameters, and the path of the request. */
	static Stream<Arguments> pathsWithNames() {
		return Stream.of(arguments("/:id/copies/:id", "{ \"id\": 7 }", "/7/copies/7"),
				arguments("/:id\\:close", "{ \"id\": 7 }", "/7:close"),
				arguments("/:id-copy", "{ \"id\": 7 }", "/7-copy"),
				arguments("/:team/:id", "{ \"team\": \":id\", \"id\": 7 }", "/:id/7"),
				arguments("/:id/{id}", "{ \"id\": 7 }", "/7/{id}"),
				arguments("/{tenant:id}/copies", "{ \"id\": 7 }", "/{tenant7}/copies"),
				arguments("/\\{tenant:id}/copies", "{ \"id\": 7 }", "/{tenant7}/copies"),
				arguments("/{tenant/:id", "{ \"id\": 7 }", "/{tenant/7"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectPathValues")
	void prepareGivesTheErrorOfThePathParameterWhenItsValueIsIncorrect(String value, NodeErrorCode code) {
		NodePreparationResult result = action.prepare(node(ALIAS,
				getWith(TICKETS + "/:ticketId", "{ \"path\": { \"ticketId\": " + value + " } }")));

		assertOnlyError(NODE + "/request/path/ticketId", code, result);
	}

	/** Each argument: the value as JSON, and the code. A part {@code .} or {@code ..} would change the path. */
	static Stream<Arguments> incorrectPathValues() {
		return Stream.of(arguments("\"\"", NodeErrorCode.INCORRECT_VALUE),
				arguments("\".\"", NodeErrorCode.INCORRECT_VALUE), arguments("\"..\"", NodeErrorCode.INCORRECT_VALUE),
				arguments("null", NodeErrorCode.WRONG_TYPE), arguments("[ \"hidden4711\" ]", NodeErrorCode.WRONG_TYPE),
				arguments("{ \"id\": \"hidden4711\" }", NodeErrorCode.WRONG_TYPE));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("queries")
	void prepareGivesTheUrlTheQueryParametersInTheirOrderWhenTheNodeHasAQuery(String query, String expected) {
		assertEquals(TICKETS + expected, urlOf(getWith(TICKETS, "{ \"query\": " + query + " }")));
	}

	/** Each argument: the query parameters, and the query of the request. */
	static Stream<Arguments> queries() {
		return Stream.of(
				arguments("{ \"state\": \"new\", \"assignee\": \"ada\" }", "?state=new&assignee=ada"),
				arguments("{ \"filter name\": \"a&b=c d+e%#ü\" }", "?filter%20name=a%26b%3Dc%20d%2Be%25%23%C3%BC"),
				arguments("{ \"a=b&c\": \"{team}\" }", "?a%3Db%26c=%7Bteam%7D"),
				arguments("{ \"page\": 2, \"hours\": 12.50 }", "?page=2&hours=12.50"),
				arguments("{ \"max\": 1E3, \"min\": 1E-3, \"step\": 1E-7 }", "?max=1000&min=0.001&step=0.0000001"),
				arguments("{ \"max\": 1E999 }", "?max=1" + "0".repeat(999)),
				arguments("{ \"urgent\": true, \"closed\": false }", "?urgent=true&closed=false"),
				arguments("{ \"state\": \"\" }", "?state="),
				arguments("{ \"state\": null }", ""),
				arguments("{ \"room\": null, \"state\": \"new\" }", "?state=new"),
				arguments("{ \"tag\": [ \"blue\", 7, null, true, \"\" ], \"page\": 2 }",
						"?tag=blue&tag=7&tag=true&tag=&page=2"),
				arguments("{ \"tag\": [] }", ""),
				arguments("{ \"tag\": [ null ] }", ""));
	}

	@Test
	void prepareAddsTheQueryParametersToTheQueryOfTheUrlWhenTheUrlHasOne() {
		String url = urlOf(getWith(TICKETS + "?source=oc&at=a/b?c", """
				{ "query": { "state": "new", "page": 2 } }"""));

		assertEquals(TICKETS + "?source=oc&at=a/b?c&state=new&page=2", url);
	}

	/** An incorrect element of a list is an error of its query parameter, and 2 of them are 1 error. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"state\": \"hidden4711\" }", "[ \"new\", { \"state\": \"hidden4711\" } ]",
			"[ [ \"hidden4711\" ] ]", "[ {}, \"new\", [ \"hidden4711\" ] ]" })
	void prepareGivesWrongTypeWhenAQueryParameterIsAnObjectOrHasAnObjectOrAListInItsList(String value) {
		NodePreparationResult result = action.prepare(node(ALIAS, getWith(TICKETS, "{ \"query\": { \"filter\": "
				+ value + " } }")));

		assertOnlyError(NODE + "/request/query/filter", NodeErrorCode.WRONG_TYPE, result);
	}

	private String urlOf(String json) {
		return prepared(action, node(ALIAS, json)).request().uri().toString();
	}

	/** @param request the field {@code request}, as JSON */
	private static String getWith(String url, String request) {
		return "{ \"type\": \"request\", \"method\": \"GET\", \"url\": " + jsonOf(url) + ", \"request\": " + request
				+ " }";
	}

}
