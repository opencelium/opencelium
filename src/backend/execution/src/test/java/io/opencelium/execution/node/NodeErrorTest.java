package io.opencelium.execution.node;

import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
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
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.placesOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The preparation of a {@code request} node gives 1 error for each incorrect field, all errors together, and no
 * request. An error names the node and the field, and its message tells the cause and the repair without a value of the
 * node. The errors of the URL and of the parameters are in {@link NodeUrlTest}, and the errors of the body are in
 * {@link NodeBodyTest}.
 */
class NodeErrorTest {

	private static final String ALIAS = "createTicket_1";

	private static final String NODE = "/draft/nodes/createTicket_1";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void prepareGivesTheErrorsOfThe2FieldsWhenTheNodeHas2IncorrectFields() {
		NodePreparationResult result = action.prepare(node(ALIAS, """
				{ "type": "request", "method": "PUT", "url": "https://tickets.example.com/tickets/:ticketId",
				  "request": { "path": { "ticketId": "" }, "header": { "X-Team": "blue\\r\\nX-Admin: 1" },
				               "body": { "subject": "Router" } } }"""));

		assertEquals(List.of(
				new NodeError("createTicket_1", "/draft/nodes/createTicket_1/request/path/ticketId",
						NodeErrorCode.INCORRECT_VALUE,
						"The path parameter ticketId of the node createTicket_1 cannot be empty, \".\" or \"..\"."
								+ " Set another value in the workflow."),
				new NodeError("createTicket_1", "/draft/nodes/createTicket_1/request/header/X-Team",
						NodeErrorCode.INCORRECT_VALUE,
						"The header X-Team of the node createTicket_1 has a character that a header cannot have, for"
								+ " example a line break. Remove the character in the workflow.")),
				errorsOf(result));
	}

	/** The JSON of the node has its fields in another order. */
	@Test
	void prepareGivesTheErrorsInTheOrderOfTheRequestWhenEachFieldIsIncorrect() {
		NodePreparationResult result = action.prepare(node(ALIAS, """
				{ "request": { "body": { "reporter": { "name": "Ada" }, "subject": "Router", "tags": [ [ "blue" ] ] },
				               "header": { "X-Team": [ "blue" ], "X-City": "Zürich", "X-Price": "7 €" },
				               "query": { "filter": { "state": "new" }, "page": 1, "sort": [ {} ] },
				               "path": { "ticketId": "", "id": ".." } },
				  "contentType": "application/x-www-form-urlencoded; note=\\"€\\"",
				  "url": "https://ada@tickets.example.com/tickets/:ticketId/copies/:id",
				  "method": "TRACE", "type": "request" }"""));

		assertEquals(List.of(NODE + "/method INCORRECT_VALUE", NODE + "/url INCORRECT_VALUE",
				NODE + "/contentType INCORRECT_VALUE", NODE + "/request/path/ticketId INCORRECT_VALUE",
				NODE + "/request/path/id INCORRECT_VALUE", NODE + "/request/query/filter WRONG_TYPE",
				NODE + "/request/query/sort WRONG_TYPE", NODE + "/request/header/X-Team WRONG_TYPE",
				NODE + "/request/header/X-Price INCORRECT_VALUE", NODE + "/request/body/reporter WRONG_TYPE",
				NODE + "/request/body/tags WRONG_TYPE"), placesOf(result));
	}

	/** The node has 60 incorrect query parameters and 60 incorrect headers. */
	@Test
	void prepareGivesTheFirst100ErrorsWhenTheNodeHas120IncorrectFields() {
		String query = IntStream.range(0, 60).mapToObj(i -> "\"q" + i + "\": {}").collect(Collectors.joining(", "));
		String header = IntStream.range(0, 60).mapToObj(i -> "\"H" + i + "\": []").collect(Collectors.joining(", "));

		NodePreparationResult result = action.prepare(node(ALIAS, postWith("\"request\": { \"query\": { " + query
				+ " }, \"header\": { " + header + " } }")));

		assertEquals(
				Stream.concat(IntStream.range(0, 60).mapToObj(i -> NODE + "/request/query/q" + i + " WRONG_TYPE"),
						IntStream.range(0, 40).mapToObj(i -> NODE + "/request/header/H" + i + " WRONG_TYPE"))
					.toList(),
				placesOf(result));
	}

	@Test
	void prepareEscapesTheNameInThePathOfTheErrorWhenItHasASlashOrATilde() {
		NodePreparationResult result = action.prepare(node(ALIAS, postWith("""
				"request": { "query": { "a/b~c": {}, "~1": {} } }""")));

		assertEquals(List.of(NODE + "/request/query/a~1b~0c WRONG_TYPE", NODE + "/request/query/~01 WRONG_TYPE"),
				placesOf(result));
	}

	/** A method is a token of HTTP. {@code CONNECT} and {@code TRACE} are not permitted, in each case of the letters. */
	@ParameterizedTest(name = "[{0}]")
	@ValueSource(strings = { "", "GET /hidden4711", "GET\r\nX-hidden4711: 1", "hidden4711é", "(hidden4711)", "CONNECT",
			"connect", "TRACE", "Trace" })
	void prepareGivesIncorrectValueWhenTheMethodIsNoTokenOrIsConnectOrTrace(String method) {
		NodePreparationResult result = action.prepare(node(ALIAS, """
				{ "type": "request", "method": %s, "url": "https://tickets.example.com/tickets" }"""
			.formatted(jsonOf(method))));

		assertOnlyError(NODE + "/method", NodeErrorCode.INCORRECT_VALUE, result);
	}

	/** The text of the last 2 numbers would have 1,000,000,000 digits, so the preparation must not make it. */
	@ParameterizedTest(name = "{0} in {1}")
	@MethodSource("numbersWithTooManyDigits")
	void prepareGivesIncorrectValueWhenTheTextOfANumberHasMoreThan1000Digits(String number, String place, String path,
			String json) {
		NodeInput node = node(ALIAS, json.replace("NUMBER", number));

		NodePreparationResult result = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> action.prepare(node));

		assertOnlyError(NODE + path, NodeErrorCode.INCORRECT_VALUE, result);
		assertFalse(result.toString().contains("1E"), "the number in " + result);
	}

	/** Each argument: the number, its place, the path of the error, and the node with {@code NUMBER} for the number. */
	static Stream<Arguments> numbersWithTooManyDigits() {
		return Stream.of("1E1000", "1E999999999", "1E-999999999").flatMap(number -> Stream.of(
				arguments(number, "a path parameter", "/request/path/ticketId", """
						{ "type": "request", "method": "GET", "url": "https://tickets.example.com/tickets/:ticketId",
						  "request": { "path": { "ticketId": NUMBER } } }"""),
				arguments(number, "a query parameter", "/request/query/max", postWith("""
						"request": { "query": { "max": NUMBER } }""")),
				arguments(number, "a header", "/request/header/X-Max", postWith("""
						"request": { "header": { "X-Max": NUMBER } }""")),
				arguments(number, "a field of a form", "/request/body/max", postWith("""
						"contentType": "application/x-www-form-urlencoded", "request": { "body": { "max": NUMBER } }""")),
				arguments(number, "a list of a form", "/request/body/sizes", postWith("""
						"contentType": "application/x-www-form-urlencoded",
						"request": { "body": { "sizes": [ 7, NUMBER ] } }""")),
				arguments(number, "a text body", "/request/body", postWith("""
						"contentType": "text/plain", "request": { "body": NUMBER }"""))));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldsWithoutAText")
	void prepareGivesWrongTypeWhenTheMethodTheUrlOrContentTypeIsAListOrNull(String field, String json) {
		assertOnlyError(NODE + "/" + field, NodeErrorCode.WRONG_TYPE, action.prepare(node(ALIAS, json)));
	}

	/** Each argument: the field, and the node. */
	static Stream<Arguments> fieldsWithoutAText() {
		return Stream.of(
				arguments("method", """
						{ "type": "request", "method": null, "url": "https://tickets.example.com/tickets" }"""),
				arguments("url", """
						{ "type": "request", "method": "GET", "url": null }"""),
				arguments("contentType", postWith("""
						"contentType": null, "request": { "body": { "id": 1 } }""")),
				arguments("method", """
						{ "type": "request", "method": [ "hidden4711" ],
						  "url": "https://tickets.example.com/tickets" }"""),
				arguments("url", """
						{ "type": "request", "method": "GET", "url": [ "https://hidden4711.example.com/tickets" ] }"""),
				arguments("contentType", postWith("""
						"contentType": [ "hidden4711" ], "request": { "body": { "id": 1 } }""")));
	}

	/**
	 * The parameters, the headers and a form body have 10,485,760 characters or less together. Each node here is much
	 * smaller than its request. A field after the incorrect one has no error, so the query parameter {@code last} has none.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("nodesWithTooManyCharacters")
	void prepareGivesIncorrectValueOnlyForTheFieldThatGoesAboveTheLimitWhenTheRequestIsTooLarge(String place,
			String path, String json) {
		NodeInput node = node(ALIAS, json);

		NodePreparationResult result = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> action.prepare(node));

		assertOnlyError(NODE + path, NodeErrorCode.INCORRECT_VALUE, result);
	}

	/** Each argument: the place of the value, the path of the error, and the node. */
	static Stream<Arguments> nodesWithTooManyCharacters() {
		String numbers = "[ " + "1E999, ".repeat(11_000) + "0 ]";
		String longText = jsonOf("a".repeat(6_000));
		String longName = "n".repeat(6_000);
		String twoThousandValues = "[ " + "0, ".repeat(2_000) + "0 ]";
		return Stream.of(
				arguments("a path parameter that the URL names 2,000 times", "/request/path/id", """
						{ "type": "request", "method": "GET", "url": "https://tickets.example.com%s",
						  "request": { "path": { "id": %s }, "query": { "last": {} } } }"""
					.formatted("/:id".repeat(2_000), longText)),
				arguments("a list of numbers in a query parameter", "/request/query/max",
						postWith("\"request\": { \"query\": { \"max\": " + numbers + ", \"last\": {} } }")),
				arguments("a long name of a query parameter with a list", "/request/query/" + longName,
						postWith("\"request\": { \"query\": { \"" + longName + "\": " + twoThousandValues
								+ ", \"last\": {} } }")),
				arguments("a list of numbers in a form", "/request/body/max",
						postWith("\"contentType\": \"application/x-www-form-urlencoded\", \"request\": { \"body\": { \"max\": "
								+ numbers + ", \"last\": {} } }")),
				arguments("a query and a form that are too large together", "/request/body/max",
						postWith("\"contentType\": \"application/x-www-form-urlencoded\", \"request\": { \"query\": { \"max\": [ "
								+ "1E999, ".repeat(5_500) + "0 ] }, \"body\": { \"max\": [ " + "1E999, ".repeat(5_500)
								+ "0 ], \"last\": {} } }")));
	}

	@Test
	void prepareGivesIncorrectValueOnlyFor1HeaderWhenTheHeadersAreTooLarge() {
		String headers = IntStream.range(0, 11_000).mapToObj(i -> "\"X-" + i + "\": 1E999")
			.collect(Collectors.joining(", "));

		NodePreparationResult result = action.prepare(node(ALIAS, postWith("\"request\": { \"header\": { " + headers
				+ " } }")));

		assertEquals(1, placesOf(result).size());
		assertTrue(placesOf(result).getFirst().matches(NODE + "/request/header/X-1\\d{4} INCORRECT_VALUE"),
				placesOf(result).getFirst());
	}

	@Test
	void prepareGivesNoErrorWhenTheRequestIsLargeAndBelowTheLimit() {
		NodeInput node = node(ALIAS, postWith("\"request\": { \"query\": { \"max\": [ " + "1E999, ".repeat(10_000)
				+ "0 ] } }"));

		assertInstanceOf(PreparedNode.class, action.prepare(node));
	}

	/** The name {@code max} has 3 of the 10,485,760 characters. */
	@Test
	void prepareGivesIncorrectValueFrom1CharacterAboveTheLimitWhenTheRequestIsLarge() {
		String atTheLimit = "a".repeat(10_485_757);

		assertInstanceOf(PreparedNode.class,
				action.prepare(node(ALIAS, postWith("\"request\": { \"query\": { \"max\": " + jsonOf(atTheLimit) + " } }"))));
		assertOnlyError(NODE + "/request/query/max", NodeErrorCode.INCORRECT_VALUE, action.prepare(
				node(ALIAS, postWith("\"request\": { \"query\": { \"max\": " + jsonOf(atTheLimit + "a") + " } }"))));
	}

	/**
	 * The path and the query have {@code /search?text=} and the value, and the euro sign has 9 encoded characters. The
	 * query parameter {@code last} is incorrect too, and it has no error, because the URL is above the limit.
	 */
	@Test
	void prepareGivesIncorrectValueOnlyForTheUrlFrom1CharacterAboveTheLimitWhenTheEncodedUrlIsLong() {
		String atTheLimit = "https://tickets.example.com/search?text=" + "a".repeat(10_485_760 - 13 - 9) + "\u20ac";
		String node = """
				{ "type": "request", "method": "GET", "url": "%s", "request": { "query": { "last": %s } } }""";

		assertInstanceOf(PreparedNode.class, action.prepare(node(ALIAS, node.formatted(atTheLimit, "1"))));
		NodePreparationResult result = action.prepare(node(ALIAS, node.formatted(atTheLimit + "a", "{}")));

		assertOnlyError(NODE + "/url", NodeErrorCode.INCORRECT_VALUE, result);
		assertEquals("The URL of the node " + ALIAS + " is too long. The encoded URL with the values of its placeholders can"
				+ " have 10485760 characters. Use a shorter URL or shorter values.",
				assertInstanceOf(IncorrectNode.class, result).errors().getFirst().message());
	}

	@Test
	void prepareGivesTheErrorOfTheUrlAndOfTheLimitWhenTheUrlIsIncorrectAndTheRequestIsTooLarge() {
		NodeInput node = node(ALIAS, """
				{ "type": "request", "method": "GET", "url": "ftp://tickets.example.com%s",
				  "request": { "path": { "id": %s }, "query": { "last": {} } } }"""
			.formatted("/:id".repeat(2_000), jsonOf("a".repeat(6_000))));

		assertEquals(List.of(NODE + "/url NO_ADDRESS", NODE + "/request/path/id INCORRECT_VALUE"),
				placesOf(action.prepare(node)));
	}

	/** An error that is about 2 headers has the place of the second one. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectHeaders")
	void prepareGivesTheErrorOfTheHeaderWhenItsNameOrItsValueIsIncorrect(String description, String name,
			NodeErrorCode code, String header) {
		NodePreparationResult result = action.prepare(node(ALIAS, postWith("\"request\": { \"header\": { " + header
				+ " } }")));

		assertOnlyError(NODE + "/request/header/" + name, code, result);
	}

	/** Each argument: a description, the name of the incorrect header, the code, and the headers. */
	static Stream<Arguments> incorrectHeaders() {
		return Stream.of(
				arguments("a name that is no token of HTTP", "X Team", NodeErrorCode.INCORRECT_VALUE, """
						"X Team": "hidden4711\""""),
				arguments("an empty name", "", NodeErrorCode.INCORRECT_VALUE, """
						"": "hidden4711\""""),
				arguments("a line break", "X-Team", NodeErrorCode.INCORRECT_VALUE, """
						"X-Team": "7\\r\\nX-Admin: hidden4711\""""),
				arguments("a control character of ASCII", "X-Team", NodeErrorCode.INCORRECT_VALUE, """
						"X-Team": "hidden4711\\u0000\""""),
				arguments("a control character outside ASCII", "X-Team", NodeErrorCode.INCORRECT_VALUE, """
						"X-Team": "hidden4711\\u0085\""""),
				arguments("a character outside ISO-8859-1", "X-Team", NodeErrorCode.INCORRECT_VALUE, """
						"X-Team": "hidden4711 €\""""),
				arguments("2 names that differ only in the case", "x-team", NodeErrorCode.INCORRECT_VALUE, """
						"X-Team": "blue", "x-team": "hidden4711\""""),
				arguments("a list", "X-Team", NodeErrorCode.WRONG_TYPE, """
						"X-Team": [ "hidden4711" ]"""),
				arguments("an object", "X-Team", NodeErrorCode.WRONG_TYPE, """
						"X-Team": { "name": "hidden4711" }"""));
	}

}
