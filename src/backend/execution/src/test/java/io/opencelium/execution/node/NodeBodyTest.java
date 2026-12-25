package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.prepared;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The body of a {@code request} node in the formats form and text. The field {@code contentType}, or else the header
 * {@code Content-Type}, gives the format. A form accepts only an object, and each of its fields follows the rules of a
 * query parameter. A text accepts only 1 value. XML and multipart are formats that the engine cannot write.
 */
class NodeBodyTest {

	private static final String ALIAS = "createTicket_1";

	private static final String NODE = "/draft/nodes/createTicket_1";

	private static final String FORM = "application/x-www-form-urlencoded";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("forms")
	void prepareGivesAFormBodyWith1PairForEachValueWhenTheFormatIsAForm(String body, String expected) {
		assertEquals(expected, requestOf(FORM, body).body());
	}

	/** Each argument: the body of the node, and the body of the request. */
	static Stream<Arguments> forms() {
		return Stream.of(
				arguments("{ \"subject\": \"Router 7\", \"assignee\": \"ada\" }", "subject=Router+7&assignee=ada"),
				arguments("{ \"tags\": [ \"blue\", 7, null, \"new\" ], \"empty\": [], \"room\": null }",
						"tags=blue&tags=7&tags=new"),
				arguments("{ \"priority\": 3, \"hours\": 12.50 }", "priority=3&hours=12.50"),
				arguments("{ \"max\": 1E3, \"min\": 1E-3, \"step\": 1E-7 }", "max=1000&min=0.001&step=0.0000001"),
				arguments("{ \"max\": 1E999 }", "max=1" + "0".repeat(999)),
				arguments("{ \"urgent\": true, \"closed\": false, \"note\": \"\" }", "urgent=true&closed=false&note="),
				arguments("{ \"a&b\": \"c=d+e/%\\r\\nü\" }", "a%26b=c%3Dd%2Be%2F%25%0D%0A%C3%BC"),
				arguments("{ \"{#note}\": \"{team}\" }", "%7B%23note%7D=%7Bteam%7D"),
				arguments("{}", ""));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("textBodies")
	void prepareGivesTheTextOfTheValueWhenTheFormatIsAText(String body, String expected) {
		assertEquals(expected, requestOf("text/plain", body).body());
	}

	/** Each argument: the body of the node, and the body of the request. */
	static Stream<Arguments> textBodies() {
		return Stream.of(arguments("\"Störung in \\\"A 7\\\"\\n{team}\"", "Störung in \"A 7\"\n{team}"),
				arguments("\"\"", ""), arguments("4711", "4711"), arguments("12.50", "12.50"),
				arguments("1E3", "1000"), arguments("1E-3", "0.001"), arguments("1E-7", "0.0000001"),
				arguments("1E999", "1" + "0".repeat(999)), arguments("true", "true"), arguments("false", "false"));
	}

	/** The first media type gives the format. The header goes out as typed, also with another format. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("formats")
	void prepareGivesTheBodyInTheFormatThatCountsAndTheMediaTypeThatGoesOut(String description, String fields,
			String expectedBody, String expectedMediaType) {
		PreparedRequest request = prepared(action, node(ALIAS, postWith(fields))).request();

		assertAll(description, () -> assertEquals(expectedBody, request.body()),
				() -> assertEquals(expectedMediaType, mediaTypeOf(request)));
	}

	/** Each argument: a description, the fields of the node, and the body and the media type of the request. */
	static Stream<Arguments> formats() {
		return Stream.of(arguments("a form from the field contentType", """
				"contentType": "application/x-www-form-urlencoded; charset=UTF-8",
				"request": { "body": { "id": 1 } }""", "id=1", "application/x-www-form-urlencoded; charset=UTF-8"),
				arguments("an empty form", """
						"contentType": "application/x-www-form-urlencoded", "request": { "body": {} }""", "", FORM),
				arguments("a form from the header", """
						"request": { "header": { "content-type": "application/x-www-form-urlencoded" },
						             "body": { "id": 1 } }""", "id=1", FORM),
				arguments("a form with a JSON media type in the header", """
						"contentType": "application/x-www-form-urlencoded",
						"request": { "header": { "Content-Type": "application/json" }, "body": { "id": 1 } }""", "id=1",
						"application/json"),
				arguments("a text with a form in the header", """
						"contentType": "text/csv",
						"request": { "header": { "Content-Type": "application/x-www-form-urlencoded" },
						             "body": "id;name" }""", "id;name", FORM),
				arguments("a form from the header, and a contentType with a line break", """
						"contentType": "text/plain\\r\\nX-Admin: 1",
						"request": { "header": { "Content-Type": "application/x-www-form-urlencoded" },
						             "body": { "id": 1 } }""", "id=1", FORM),
				arguments("a header, and a contentType with a character that a header cannot have", """
						"contentType": "application/x-www-form-urlencoded; note=\\"€\\"",
						"request": { "header": { "Content-Type": "application/x-www-form-urlencoded" },
						             "body": { "id": 1 } }""", "id=1", FORM));
	}

	/** Without a header {@code Content-Type}, the field {@code contentType} goes out as a header. */
	@Test
	void prepareGivesIncorrectValueWhenContentTypeGoesOutAndHasACharacterThatAHeaderCannotHave() {
		NodePreparationResult result = action.prepare(node(ALIAS, postWith("""
				"contentType": "application/json; profile=\\"hidden4711 €\\"",
				"request": { "body": { "subject": "Router" } }""")));

		assertOnlyError(NODE + "/contentType", NodeErrorCode.INCORRECT_VALUE, result);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"hidden4711\"", "4711", "true", "null", "[ { \"subject\": \"hidden4711\" } ]" })
	void prepareGivesWrongTypeForTheBodyWhenAFormIsNoObject(String body) {
		assertOnlyError(NODE + "/request/body", NodeErrorCode.WRONG_TYPE, resultOf(FORM, body));
	}

	/** An incorrect element of a list is an error of its field. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"name\": \"hidden4711\" }", "[ \"blue\", { \"name\": \"hidden4711\" } ]",
			"[ [ \"hidden4711\" ], {} ]" })
	void prepareGivesWrongTypeForTheFieldWhenAFieldOfAFormIsAnObjectOrHasAnObjectOrAListInItsList(String value) {
		NodePreparationResult result = resultOf(FORM, "{ \"subject\": \"Router\", \"reporter\": " + value + " }");

		assertOnlyError(NODE + "/request/body/reporter", NodeErrorCode.WRONG_TYPE, result);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "[ \"hidden4711\" ]", "{ \"subject\": \"hidden4711\" }" })
	void prepareGivesWrongTypeForTheBodyWhenATextIsNullAListOrAnObject(String body) {
		assertOnlyError(NODE + "/request/body", NodeErrorCode.WRONG_TYPE, resultOf("text/plain", body));
	}

	/** The writer of a JSON text stops at a limit of the levels. */
	@Test
	void prepareGivesIncorrectValueForTheBodyWhenAJsonBodyHasTooManyLevels() {
		Object body = "hidden4711";
		for (int level = 0; level < 2_000; level++) {
			body = List.of(body);
		}
		NodeInput node = new NodeInput(ALIAS, NODE, Map.of("type", "request", "method", "POST", "url",
				"https://tickets.example.com/tickets", "request", Map.of("body", body)), RunFixture.DEFAULT_LIMITS,
				CalculationFixture.DEFAULT_LIMITS, Map.of());

		assertOnlyError(NODE + "/request/body", NodeErrorCode.INCORRECT_VALUE, action.prepare(node));
	}

	/** The field that gives the format has the 1 error of the node, also when it has a second reason. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("unknownFormats")
	void prepareGivesUnknownFormatWhenTheFormatIsXmlOrMultipart(String description, String field, String fields) {
		assertOnlyError(NODE + "/" + field, NodeErrorCode.UNKNOWN_FORMAT, action.prepare(node(ALIAS, postWith(fields))));
	}

	/** Each argument: a description, the field with the format, and the fields of the node. */
	static Stream<Arguments> unknownFormats() {
		return Stream.of(arguments("XML", "contentType", """
				"contentType": "application/xml", "request": { "body": { "subject": "hidden4711" } }"""),
				arguments("XML with a charset", "contentType", """
						"contentType": "text/xml; charset=UTF-8", "request": { "body": "<id>hidden4711</id>" }"""),
				arguments("XML with a character that a header cannot have", "contentType", """
						"contentType": "application/xml; note=\\"hidden4711 €\\"", "request": { "body": { "id": 1 } }"""),
				arguments("a type with the suffix xml", "contentType", """
						"contentType": "application/soap+xml", "request": { "body": null }"""),
				arguments("multipart", "contentType", """
						"contentType": "multipart/form-data", "request": { "body": { "subject": "hidden4711" } }"""),
				arguments("XML from the header", "request/header/Content-Type", """
						"request": { "header": { "Content-Type": "application/xml" },
						             "body": { "id": "hidden4711" } }"""),
				arguments("multipart from the header, with its name as typed", "request/header/content-type", """
						"request": { "header": { "content-type": "multipart/form-data" },
						             "body": { "id": "hidden4711" } }"""),
				arguments("XML from the header, and a contentType without a format", "request/header/Content-Type", """
						"contentType": "json",
						"request": { "header": { "Content-Type": "text/xml" }, "body": { "id": "hidden4711" } }"""),
				arguments("XML with a JSON media type in the header", "contentType", """
						"contentType": "application/xml",
						"request": { "header": { "Content-Type": "application/json" },
						             "body": { "id": "hidden4711" } }"""));
	}

	@Test
	void prepareTellsThePossibleFormatsInTheMessageWhenTheFormatIsXml() {
		NodeError error = errorsOf(resultOf("application/xml", "{ \"id\": 1 }")).getFirst();

		assertEquals("The engine cannot write the format of the body of the node createTicket_1. Set a media type of"
				+ " JSON, of a form or of a text in the workflow.", error.message());
	}

	/** @param body the body of the node, as JSON */
	private NodePreparationResult resultOf(String contentType, String body) {
		return action.prepare(aPost(contentType, body));
	}

	/** @param body the body of the node, as JSON */
	private PreparedRequest requestOf(String contentType, String body) {
		return prepared(action, aPost(contentType, body)).request();
	}

	private static NodeInput aPost(String contentType, String body) {
		return node(ALIAS, postWith("\"contentType\": \"" + contentType + "\", \"request\": { \"body\": " + body + " }"));
	}

	/** @return the value of the header {@code Content-Type}, whose name has the case of the node */
	private static String mediaTypeOf(PreparedRequest request) {
		Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		headers.putAll(request.headers());
		return headers.get("Content-Type");
	}

}
