package io.opencelium.execution.node;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.testsupport.fake.FakeRunValues;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.noElementForm;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.filled;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.getOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The fill puts the values of the run into the request of a node. A body value that is only 1 reference or 1 expression
 * keeps its JSON type. A reference in a text with other characters gives the text of its value, and {@code null} gives an
 * empty text. A full query parameter or header with {@code null} does not go out, and a list gives 1 query parameter for
 * each element. The filled values give the format of the body and its media type.
 * <p>
 * A value is only data: the action reads no reference, no placeholder, no escape and no {@code :name} in it. The filled
 * request has the values for the later nodes.
 * <p>
 * Each test fills a {@code request} node, because its filled request is ready to send. In most tests, the run has 1 value
 * at {@value #VALUE}.
 */
class NodeValueTest {

	private static final String ALIAS = "updateTicket_1";

	private static final String TICKETS = "https://tickets.example.com/tickets";

	private static final String VALUE = "{#getTicket_1.rs.body.$.value}";

	private static final String VALUE_OR_NULL = "{#getTicket_1.rs.body.$.value?}";

	private static final String FORM = "application/x-www-form-urlencoded";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "4711", "\"4711\"", "12.5", "12345678901234567890", "true", "null", "[ 7, [ \"blue\", null ] ]",
			"{ \"id\": 4711, \"tags\": [] }" })
	void fillKeepsTheJsonTypeWhenABodyValueIsOnly1Reference(String value) {
		String body = requestOf(postWith("""
				"request": { "body": { "ticket": { "CI": "{#getTicket_1.rs.body.$.value}" },
				                       "notes": [ 1, "{#getTicket_1.rs.body.$.value}" ] } }"""), aValue(value)).body();

		assertEquals(valueOf("{ \"ticket\": { \"CI\": " + value + " }, \"notes\": [ 1, " + value + " ] }"), valueOf(body));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "4711", "\"4711\"", "null", "[ 7 ]", "{ \"id\": 4711 }" })
	void fillGivesTheValueAsTheBodyWhenTheFullJsonBodyIsOnly1Reference(String value) {
		String body = requestOf(postWith("""
				"request": { "body": "{#getTicket_1.rs.body.$.value}" }"""), aValue(value)).body();

		assertEquals(valueOf(value), valueOf(body));
	}

	/** The value at the reference is the number 4711. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("expressions")
	void fillGivesTheResultOfTheExpressionWithItsJsonTypeWhenABodyValueIsAnExpression(String expression,
			String expected) {
		String body = requestOf(postWith("\"request\": { \"body\": { \"CI\": " + expressionOf(expression) + " } }"),
				aValue("4711")).body();

		assertEquals(valueOf("{ \"CI\": " + expected + " }"), valueOf(body));
	}

	/** Each argument: the expression, and its result as JSON. */
	static Stream<Arguments> expressions() {
		return Stream.of(arguments(VALUE, "4711"), arguments("concat('CI ', " + VALUE + ")", "\"CI 4711\""),
				arguments(VALUE + " == '4711'", "true"), arguments("[ " + VALUE + ", null ]", "[ 4711, null ]"),
				arguments("null", "null"), arguments("'{token} {#global.limit}'", "\"{token} {#global.limit}\""));
	}

	/** A missing value and {@code null} are equal here, because the reference ends with a question mark. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("answersWithoutAValue")
	void fillGivesNullAnEmptyTextAndNoParameterOrHeaderWhenTheReferencePermitsAMissingValue(String description,
			ValueAnswer answer) {
		PreparedRequest request = requestOf(postWith("""
				"request": { "query": { "room": "{#getTicket_1.rs.body.$.value?}", "state": "new",
				                        "note": "in {#getTicket_1.rs.body.$.value?}" },
				             "header": { "X-Room": "{#getTicket_1.rs.body.$.value?}", "X-Team": "blue" },
				             "body": { "room": "{#getTicket_1.rs.body.$.value?}",
				                       "note": "Room {#getTicket_1.rs.body.$.value?}." } }"""),
				new FakeRunValues().withAnswer(VALUE_OR_NULL, answer));

		assertAll(() -> assertEquals(TICKETS + "?state=new&note=in%20", request.uri().toString()),
				() -> assertFalse(request.headers().containsKey("X-Room"), "the header without a value"),
				() -> assertEquals("blue", request.headers().get("X-Team")),
				() -> assertEquals(valueOf("{ \"room\": null, \"note\": \"Room .\" }"), valueOf(request.body())));
	}

	/** Each argument: a description, and the answer of the run. */
	static Stream<Arguments> answersWithoutAValue() {
		return Stream.of(arguments("a missing value", new ValueAnswer.Missing(MissingReason.NO_PLACE)),
				arguments("null", new ValueAnswer.Value(null, false)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("textsOfValues")
	void fillGivesTheTextOfTheValueWhenTheTextHasOtherCharacters(String value, String expected) {
		PreparedRequest request = requestOf(postWith("""
				"contentType": "text/plain", "request": { "body": "CI {#getTicket_1.rs.body.$.value}!" }"""),
				aValue(value));

		assertEquals("CI " + expected + "!", request.body());
	}

	/** Each argument: the value as JSON, and its text. */
	static Stream<Arguments> textsOfValues() {
		return Stream.of(arguments("\"Router 7\"", "Router 7"), arguments("\"\"", ""), arguments("4711", "4711"),
				arguments("1E3", "1000"), arguments("1E-7", "0.0000001"), arguments("12.50", "12.50"),
				arguments("true", "true"), arguments("false", "false"),
				arguments("[ 7, \"a b\", null ]", "[7,\"a b\",null]"),
				arguments("{ \"id\": 7, \"tags\": [ \"blue\" ] }", "{\"id\":7,\"tags\":[\"blue\"]}"));
	}

	/** The path and the query are compared after their decoding. */
	@Test
	void fillGivesTheJsonTextOfAListInEachFieldWhenTheTextHasOtherCharacters() {
		PreparedRequest request = requestOf("""
				{ "type": "request", "method": "POST", "url": "https://tickets.example.com/tickets/:ticketId",
				  "request": { "path": { "ticketId": "T {#getTicket_1.rs.body.$.value}" },
				               "query": { "note": "Q {#getTicket_1.rs.body.$.value}" },
				               "header": { "X-Note": "H {#getTicket_1.rs.body.$.value}" },
				               "body": { "note": "B {#getTicket_1.rs.body.$.value}" } } }""", aValue("[ 7, \"a\" ]"));

		assertAll(() -> assertEquals("/tickets/T [7,\"a\"]", request.uri().getPath()),
				() -> assertEquals("note=Q [7,\"a\"]", request.uri().getQuery()),
				() -> assertEquals("H [7,\"a\"]", request.headers().get("X-Note")),
				() -> assertEquals(Map.of("note", "B [7,\"a\"]"), valueOf(request.body())));
	}

	@Test
	void fillGivesEachReferenceItsValueWhenATextHas2References() {
		PreparedRequest request = requestOf(postWith("""
				"request": { "header": { "X-Note": "{#loop_1.index}: {#getTicket_1.rs.body.$.value}" } }"""),
				aValue("\"Router\"").withValue("{#loop_1.index}", 37));

		assertEquals("37: Router", request.headers().get("X-Note"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("fullQueryValues")
	void fillGivesTheParametersOfTheValueWhenAQueryParameterIsOnly1Reference(String value, String expected) {
		PreparedRequest request = requestOf(postWith("""
				"request": { "query": { "state": "{#getTicket_1.rs.body.$.value}" } }"""), aValue(value));

		assertEquals(TICKETS + expected, request.uri().toString());
	}

	/** Each argument: the value as JSON, and the query of the request. */
	static Stream<Arguments> fullQueryValues() {
		return Stream.of(arguments("\"new & open\"", "?state=new%20%26%20open"), arguments("\"\"", "?state="),
				arguments("4711", "?state=4711"), arguments("1E3", "?state=1000"), arguments("false", "?state=false"),
				arguments("[ \"new\", 7, null, true ]", "?state=new&state=7&state=true"), arguments("[]", ""),
				arguments("[ null ]", ""));
	}

	@Test
	void fillGives1ParameterForEachElementWhenAListOfTheNodeHasAReference() {
		PreparedRequest request = requestOf(postWith("""
				"request": { "query": { "tag": [ "blue", "{#getTicket_1.rs.body.$.value}",
				                                 "T{#getTicket_1.rs.body.$.value}" ] } }"""), aValue("7"));

		assertEquals(TICKETS + "?tag=blue&tag=7&tag=T7", request.uri().toString());
	}

	/** The last element gives {@code null}, so it gives no parameter. */
	@Test
	void fillGives1ParameterForEachResultWhenTheElementsOfAListAreExpressions() {
		PreparedRequest request = requestOf(postWith("""
				"request": { "query": { "tag": [ "a", { "$oc_expr": "{#getTicket_1.rs.body.$.value}" },
				                                 { "$oc_expr": "concat('T', {#getTicket_1.rs.body.$.value})" },
				                                 { "$oc_expr": "null" } ] } }"""), aValue("7"));

		assertEquals(TICKETS + "?tag=a&tag=7&tag=T7", request.uri().toString());
	}

	/** The expression of the header {@code X-Room} gives {@code null}, and so does the one of the parameter {@code room}. */
	@Test
	void fillGivesTheResultsOfTheExpressionsWhenTheyAreInTheParametersAndTheHeaders() {
		PreparedRequest request = requestOf("""
				{ "type": "request", "method": "GET", "url": "https://tickets.example.com/tickets/:ticketId",
				  "request": { "path": { "ticketId": { "$oc_expr": "{#getTicket_1.rs.body.$.value}" } },
				               "query": { "tag": { "$oc_expr": "split('blue,new', ',')" }, "room": { "$oc_expr": "null" } },
				               "header": { "X-Open": { "$oc_expr": "{#getTicket_1.rs.body.$.value} == 7" },
				                           "X-Room": { "$oc_expr": "null" } } } }""", aValue("7"));

		assertAll(() -> assertEquals(TICKETS + "/7?tag=blue&tag=new", request.uri().toString()),
				() -> assertEquals("true", request.headers().get("X-Open")),
				() -> assertFalse(request.headers().containsKey("X-Room"), "the header without a value"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("singleValues")
	void fillGivesTheTextOfTheValueWhenAHeaderIsOnly1Reference(String value, String expected) {
		PreparedRequest request = requestOf(postWith("""
				"request": { "header": { "X-Value": "{#getTicket_1.rs.body.$.value}" } }"""), aValue(value));

		assertEquals(expected, request.headers().get("X-Value"));
	}

	/** Each argument: the value as JSON, and its text. */
	static Stream<Arguments> singleValues() {
		return Stream.of(arguments("\"Team blue\"", "Team blue"), arguments("4711", "4711"), arguments("1E3", "1000"),
				arguments("true", "true"), arguments("false", "false"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("pathValues")
	void fillEncodesTheValueAs1PartOfThePathWhenAPathParameterIsOnly1Reference(String value, String expected) {
		PreparedRequest request = requestOf("""
				{ "type": "request", "method": "GET", "url": "https://tickets.example.com/tickets/:ticketId/close",
				  "request": { "path": { "ticketId": "{#getTicket_1.rs.body.$.value}" } } }""", aValue(value));

		assertEquals(TICKETS + "/" + expected + "/close", request.uri().toString());
	}

	/** Each argument: the value as JSON, and its part of the path. */
	static Stream<Arguments> pathValues() {
		return Stream.of(arguments("\"a/b\"", "a%2Fb"), arguments("\"../admin\"", "..%2Fadmin"),
				arguments("\"a?b#c\"", "a%3Fb%23c"), arguments("\"100%\"", "100%25"), arguments("4711", "4711"),
				arguments("1E3", "1000"), arguments("true", "true"));
	}

	/**
	 * Only the characters that a URL does not permit are encoded in {@code url}, so a value can have more than 1 part. A
	 * number sign of a value is encoded too, because it would cut off the rest of the URL.
	 */
	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("urlValues")
	void fillEncodesOnlyTheCharactersThatAUrlDoesNotPermitWhenTheUrlHasAReference(String url, String value,
			String expected) {
		assertEquals(expected, requestOf(getOf(url), aValue(value)).uri().toString());
	}

	/** Each argument: the URL of the node, the value as JSON, and the URL of the request. */
	static Stream<Arguments> urlValues() {
		return Stream.of(arguments(TICKETS + "/" + VALUE, "4711", TICKETS + "/4711"),
				arguments(TICKETS + "/" + VALUE, "\"Router 7/a\"", TICKETS + "/Router%207/a"),
				arguments(TICKETS + "/" + VALUE, "\"A%2F7\"", TICKETS + "/A%2F7"),
				arguments(TICKETS + "/" + VALUE, "\"{token}/:ticketId\"", TICKETS + "/%7Btoken%7D/:ticketId"),
				arguments(TICKETS + "/" + VALUE, "\"a\\\\:b\"", TICKETS + "/a%5C:b"),
				arguments(TICKETS + "/" + VALUE + "/close", "\"7#a\"", TICKETS + "/7%23a/close"),
				arguments(VALUE, "\"https://tickets.example.com/tickets/7#a\"", TICKETS + "/7%23a"),
				arguments(TICKETS + "?state=" + VALUE, "\"new & open\"", TICKETS + "?state=new%20&%20open"),
				arguments(VALUE, "\"https://tickets.example.com/tickets?page=2\"", TICKETS + "?page=2"),
				arguments(VALUE + "/tickets", "\"https://tickets.example.com\"", TICKETS),
				arguments(TICKETS + "/" + VALUE_OR_NULL + "/close", "null", TICKETS + "//close"));
	}

	/** The value has the form of the {@code :name} part of the node. */
	@Test
	void fillGivesOnlyTheNameOfTheNodeAValueWhenAValueInTheUrlHasTheSameName() {
		PreparedRequest request = requestOf("""
				{ "type": "request", "method": "GET",
				  "url": "https://tickets.example.com/tickets/{#getTicket_1.rs.body.$.value}/:id",
				  "request": { "path": { "id": 7 } } }""", aValue("\":id\""));

		assertEquals(TICKETS + "/:id/7", request.uri().toString());
	}

	/** The number sign of the escape is a character of the text, so it starts no fragment. */
	@Test
	void fillGivesTheTextOfTheEscapeAndTheNextPathParameterWhenTheUrlHasTheEscapeOfAReference() {
		PreparedRequest request = requestOf("""
				{ "type": "request", "method": "GET", "url": "https://tickets.example.com/tickets/{##note}/:id",
				  "request": { "path": { "id": 7 } } }""", new FakeRunValues());

		assertEquals(TICKETS + "/%7B%23note%7D/7", request.uri().toString());
	}

	/** The characters in the path of the reference divide no URL, and {@code :c} there is no path parameter. */
	@Test
	void fillGivesTheHostOfTheValueWhenThePathOfTheReferenceHasTheCharactersThatDivideAUrl() {
		PreparedRequest request = requestOf("""
				{ "type": "request", "method": "GET",
				  "url": "https://{#getTicket_1.rs.body.$['a/b:c?d@e']}/tickets/:id",
				  "request": { "path": { "id": 7 } } }""",
				new FakeRunValues().withValue("{#getTicket_1.rs.body.$['a/b:c?d@e']}", "tickets.example.com"));

		assertEquals(TICKETS + "/7", request.uri().toString());
	}

	/** The path and the query are compared after their decoding. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{token}", "\\{token}", "{#global.limit}", "{##global.limit}", "{url} :ticketId {",
			"{ \"$oc_expr\": \"1 == 1\" }" })
	void fillKeepsTheTextOfTheValueInEachFieldWhenItHasTheFormOfAPlaceholderOrOfAReference(String value) {
		PreparedRequest request = requestOf("""
				{ "type": "request", "method": "POST", "url": "https://tickets.example.com/tickets/:ticketId",
				  "request": { "path": { "ticketId": "{#getTicket_1.rs.body.$.value}" },
				               "query": { "note": "{#getTicket_1.rs.body.$.value}" },
				               "header": { "X-Note": "{#getTicket_1.rs.body.$.value}",
				                           "X-Text": "note {#getTicket_1.rs.body.$.value}" },
				               "body": { "note": "{#getTicket_1.rs.body.$.value}",
				                         "text": "note {#getTicket_1.rs.body.$.value}" } } }""",
				new FakeRunValues().withValue(VALUE, value));

		assertAll(() -> assertEquals("/tickets/" + value, request.uri().getPath()),
				() -> assertEquals("note=" + value, request.uri().getQuery()),
				() -> assertEquals(value, request.headers().get("X-Note")),
				() -> assertEquals("note " + value, request.headers().get("X-Text")),
				() -> assertEquals(Map.of("note", value, "text", "note " + value), valueOf(request.body())));
	}

	/** An object of the external system can have the key of an expression, and a text in it can have any form. */
	@Test
	void fillKeepsAnObjectOfTheRunWhenItHasTheFormOfAnExpression() {
		String object = "{ \"$oc_expr\": \"{#global.limit}\", \"note\": [ \"{token}\", \"{##a}\" ] }";

		String body = requestOf(postWith("""
				"request": { "body": { "ticket": "{#getTicket_1.rs.body.$.value}" } }"""), aValue(object)).body();

		assertEquals(valueOf("{ \"ticket\": " + object + " }"), valueOf(body));
	}

	/** A name in the body is no value, so a reference in it is a part of the name. */
	@Test
	void fillGivesTheTextOfTheEscapeAndKeepsANameWhenTheyHaveTheFormOfAReference() {
		PreparedRequest request = requestOf(postWith("""
				"request": { "query": { "note": "{##query} {#getTicket_1.rs.body.$.value}" },
				             "header": { "X-Note": "Use {##global.limit}" },
				             "body": { "{#global.name}": "{##body}{#getTicket_1.rs.body.$.value}" } }"""), aValue("7"));

		assertAll(() -> assertEquals("note={#query} 7", request.uri().getQuery()),
				() -> assertEquals("Use {#global.limit}", request.headers().get("X-Note")),
				() -> assertEquals(Map.of("{#global.name}", "{#body}7"), valueOf(request.body())));
	}

	/** The first media type gives the format, and the header goes out as filled, also with another format. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("formats")
	void fillGivesTheBodyInTheFormatOfTheFilledMediaTypeWhenTheMediaTypeHasAReference(String description, String value,
			String fields, String expectedBody, String expectedMediaType) {
		PreparedRequest request = requestOf(postWith(fields), aValue(jsonOf(value)));

		assertAll(description, () -> assertEquals(expectedBody, request.body()),
				() -> assertEquals(List.of(expectedMediaType), mediaTypesOf(request)));
	}

	/** Each argument: a description, the text of the value, the fields of the node, and the body and the media type. */
	static Stream<Arguments> formats() {
		return Stream.of(arguments("a form", FORM, """
				"contentType": "{#getTicket_1.rs.body.$.value}", "request": { "body": { "id": 7, "tags": [ "a", "b" ] } }""",
				"id=7&tags=a&tags=b", FORM),
				arguments("a text", "text/csv", """
						"contentType": "{#getTicket_1.rs.body.$.value}", "request": { "body": "id;name" }""", "id;name",
						"text/csv"),
				arguments("JSON, from a part of the media type", "vnd.tickets+json", """
						"contentType": "application/{#getTicket_1.rs.body.$.value}", "request": { "body": "new" }""",
						"\"new\"", "application/vnd.tickets+json"),
				arguments("a form from the header", FORM, """
						"request": { "header": { "Content-Type": "{#getTicket_1.rs.body.$.value}" },
						             "body": { "id": 7 } }""", "id=7", FORM),
				arguments("a form with a JSON media type in the header", FORM, """
						"contentType": "{#getTicket_1.rs.body.$.value}",
						"request": { "header": { "Content-Type": "application/json" }, "body": { "id": 7 } }""", "id=7",
						"application/json"),
				arguments("a text with the media type of a form in the header", FORM, """
						"contentType": "text/csv",
						"request": { "header": { "Content-Type": "{#getTicket_1.rs.body.$.value}" }, "body": "id;name" }""",
						"id;name", FORM));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("forms")
	void fillGivesTheFormBodyOfTheValuesWhenTheFormatIsAForm(String body, String value, String expected) {
		PreparedRequest request = requestOf(postWith(
				"\"contentType\": \"application/x-www-form-urlencoded\", \"request\": { \"body\": " + body + " }"),
				aValue(value));

		assertEquals(expected, request.body());
	}

	/** Each argument: the body of the node, the value as JSON, and the body of the request. */
	static Stream<Arguments> forms() {
		String field = "{ \"tag\": \"" + VALUE + "\", \"id\": 7 }";
		return Stream.of(arguments(field, "\"a b&c\"", "tag=a+b%26c&id=7"),
				arguments(field, "[ \"blue\", null, 1E3 ]", "tag=blue&tag=1000&id=7"),
				arguments("{ \"tag\": \"T {#getTicket_1.rs.body.$.value}\" }", "[ 7 ]", "tag=T+%5B7%5D"),
				arguments("{ \"tag\": " + expressionOf("null") + ", \"id\": \"" + VALUE + "\" }", "true", "id=true"),
				arguments(jsonOf(VALUE), "{ \"subject\": \"Router 7\", \"tags\": [ \"a\", \"b\" ], \"room\": null }",
						"subject=Router+7&tags=a&tags=b"),
				arguments(expressionOf(VALUE), "{ \"id\": 4711 }", "id=4711"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("singleValues")
	void fillGivesTheTextOfTheValueWhenTheFullTextBodyIsOnly1Reference(String value, String expected) {
		PreparedRequest request = requestOf(postWith("""
				"contentType": "text/plain", "request": { "body": "{#getTicket_1.rs.body.$.value}" }"""), aValue(value));

		assertEquals(expected, request.body());
	}

	/** A header goes out as a text, so a later node reads a text. The header {@code X-Room} does not go out. */
	@Test
	void fillGivesTheValuesOfEachPartInTheFilledRequestWhenTheNodeHasReferences() {
		FilledRequestNode filled = filledNode("""
				{ "type": "request", "method": "POST", "url": "https://tickets.example.com/tickets/:ticketId",
				  "request": { "path": { "ticketId": "{#getTicket_1.rs.body.$.value}" },
				               "query": { "tag": [ "{token}", "{#getTicket_1.rs.body.$.value}" ] },
				               "header": { "Content-Type": "application/json", "X-Id": "{#getTicket_1.rs.body.$.value}",
				                           "X-Room": { "$oc_expr": "null" } },
				               "body": { "id": "{#getTicket_1.rs.body.$.value}",
				                         "text": "Ticket {#getTicket_1.rs.body.$.value}" } } }""", aValue("4711"));

		assertEquals(valueOf("""
				{ "path": { "ticketId": 4711 }, "query": { "tag": [ "{token}", 4711 ] },
				  "header": { "Content-Type": "application/json", "X-Id": "4711" },
				  "body": { "id": 4711, "text": "Ticket 4711" } }"""), filled.filledRequest().parts());
	}

	/** A later node reads {@code null} from the first body, and a missing value from a part that the node does not have. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("requestsWithoutEachPart")
	void fillGivesOnlyThePartsOfTheNodeInTheFilledRequestWhenTheNodeDoesNotHaveEachPart(String json, String expected) {
		assertEquals(valueOf(expected), filledNode(json, aValue("null")).filledRequest().parts());
	}

	/** Each argument: the node, and the parts of its filled request. */
	static Stream<Arguments> requestsWithoutEachPart() {
		return Stream.of(arguments(postWith("\"request\": { \"body\": \"" + VALUE + "\" }"), "{ \"body\": null }"),
				arguments(postWith("\"request\": { \"query\": { \"page\": 2 } }"), "{ \"query\": { \"page\": 2 } }"),
				arguments(getOf(TICKETS), "{}"));
	}

	@Test
	void fillGivesTheValuesOfTheRoundWhenAPreparedNodeExecutesIn2Rounds() {
		PreparedNode prepared = preparedOperation(action, node(ALIAS, postWith("""
				"request": { "body": { "CI": "{#getTicket_1.rs.body.$.value}" } }""")));

		FilledRequestNode first = assertInstanceOf(FilledRequestNode.class,
				action.fill(prepared, List.of(37, 0), aValue("4711"), noElementForm(), Optional.empty()));
		FilledRequestNode second = assertInstanceOf(FilledRequestNode.class,
				action.fill(prepared, List.of(37, 1), aValue("\"new\""), noElementForm(), Optional.empty()));

		assertAll(() -> assertEquals(Map.of("CI", 4711), valueOf(first.request().body())),
				() -> assertEquals(List.of(37, 0), first.round()),
				() -> assertEquals(Map.of("CI", "new"), valueOf(second.request().body())),
				() -> assertEquals(List.of(37, 1), second.round()));
	}

	@Test
	void fillGivesTheRequestOfThePreparationWhenTheNodeHasFixedValues() {
		FilledRequestNode filled = filledNode("""
				{ "type": "request", "method": "PUT", "url": "https://tickets.example.com/tickets/:ticketId",
				  "request": { "path": { "ticketId": 7 }, "header": { "X-Team": "blue" }, "body": { "id": 7 } } }""",
				new FakeRunValues());

		assertAll(() -> assertEquals("PUT", filled.request().method()),
				() -> assertEquals(URI.create(TICKETS + "/7"), filled.request().uri()),
				() -> assertEquals("blue", filled.request().headers().get("X-Team")),
				() -> assertEquals(Map.of("id", 7), valueOf(filled.request().body())));
	}

	private PreparedRequest requestOf(String json, FakeRunValues values) {
		return filledNode(json, values).request();
	}

	/** Prepares and fills the {@code request} node, outside a LOOP. */
	private FilledRequestNode filledNode(String json, FakeRunValues values) {
		return assertInstanceOf(FilledRequestNode.class, filled(action, node(ALIAS, json), values));
	}

	/** @param json the value at {@link #VALUE} and at {@link #VALUE_OR_NULL}, as JSON */
	private static FakeRunValues aValue(String json) {
		return new FakeRunValues().withValue(VALUE, valueOf(json)).withValue(VALUE_OR_NULL, valueOf(json));
	}

	/** @return the JSON object of an expression */
	private static String expressionOf(String expression) {
		return "{ \"$oc_expr\": " + jsonOf(expression) + " }";
	}

	/** @return each value of the header {@code Content-Type}, whose name can have capital or small letters */
	private static List<String> mediaTypesOf(PreparedRequest request) {
		return request.headers()
			.entrySet()
			.stream()
			.filter(header -> header.getKey().equalsIgnoreCase("Content-Type"))
			.map(Map.Entry::getValue)
			.toList();
	}

}
