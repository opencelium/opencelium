package io.opencelium.execution.node;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.placesOf;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.noElementForm;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.fill;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.getOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The fill gives the errors of all fields with a value of the run together: 1 error for each field and 100 or less, each
 * with the path of its field and the round of the node. A missing value has the reason of the run. An error in an
 * expression has its position and the path of the text of the expression, but a result that the field does not accept is an
 * error of the field. An error of a field with fixed values comes from the preparation, before the first request of the
 * run, and it has no round.
 * <p>
 * No error shows a value. A value with the secret mark is an error of the engine. In most tests, the run has 1 value at
 * {@value #VALUE}.
 */
class NodeFillErrorTest {

	private static final String ALIAS = "updateTicket_1";

	private static final String NODE = "/draft/nodes/updateTicket_1";

	private static final String VALUE = "{#getTicket_1.rs.body.$.value}";

	private static final String VALUE_OR_NULL = "{#getTicket_1.rs.body.$.value?}";

	/** The expression whose result is the value at {@link #VALUE}, as JSON. */
	private static final String EXPRESSION = "{ \"$oc_expr\": \"" + VALUE + "\" }";

	private static final String FORM = "application/x-www-form-urlencoded";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void fillGivesThe2ErrorsWithTheRoundWhenAPathParameterIsEmptyAndABodyValueIsMissing() {
		NodeInput node = node(ALIAS, """
				{ "type": "request", "method": "PUT", "url": "https://tickets.example.com/tickets/:ticketId",
				  "request": { "path": { "ticketId": "{#loop_1.item.$.id}" }, "header": { "X-Team": "{#global.team}" },
				               "body": { "CI": "{#createCI_1.rs.body.$.id}", "text": "Ticket {#global.team}" } } }""");
		FakeRunValues values = new FakeRunValues().withValue("{#loop_1.item.$.id}", "")
			.withValue("{#global.team}", "blue")
			.withMissing("{#createCI_1.rs.body.$.id}", MissingReason.NO_PLACE);

		NodeFillResult result = fill(action, node, List.of(37), values);

		assertEquals(
				List.of(new NodeError("updateTicket_1", List.of(37), "/draft/nodes/updateTicket_1/request/path/ticketId",
						NodeErrorCode.INCORRECT_VALUE, null, null, ""),
						new NodeError("updateTicket_1", List.of(37), "/draft/nodes/updateTicket_1/request/body/CI",
								NodeErrorCode.MISSING_VALUE, MissingReason.NO_PLACE, null, "")),
				withoutMessages(result));
		errorsOf(result).forEach(error -> assertFalse(error.message().isBlank(), "the message at " + error.path()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("rounds")
	void fillGivesTheRoundsAroundTheNodeInTheErrorWhenTheNodeIsIncorrect(List<Integer> round) {
		NodeFillResult result = fill(action, node(ALIAS, withHeader(VALUE)), round,
				new FakeRunValues().withMissing(VALUE, MissingReason.NOT_EXECUTED));

		assertEquals(List.of(round), errorsOf(result).stream().map(NodeError::round).toList());
	}

	/** Each argument: the rounds from the outer LOOP to the inner LOOP. A node outside a LOOP has none. */
	static Stream<List<Integer>> rounds() {
		return Stream.of(List.of(), List.of(37), List.of(37, 2));
	}

	/** The reason {@code NO_ITEM} is only for a placeholder in an expression. */
	@ParameterizedTest(name = "{0}")
	@EnumSource(mode = EnumSource.Mode.EXCLUDE, names = "NO_ITEM")
	void fillGivesTheReasonOfTheRunWhenAValueIsMissing(MissingReason reason) {
		NodeFillResult result = fill(action, node(ALIAS, postWith("""
				"request": { "header": { "X-Note": "CI {#getTicket_1.rs.body.$.value}" },
				             "body": { "ticket": { "CI": "{#getTicket_1.rs.body.$.value}" } } }""")), List.of(37),
				new FakeRunValues().withMissing(VALUE, reason));

		assertEquals(
				List.of(new NodeError(ALIAS, List.of(37), NODE + "/request/header/X-Note", NodeErrorCode.MISSING_VALUE,
						reason, null, ""),
						new NodeError(ALIAS, List.of(37), NODE + "/request/body/ticket/CI", NodeErrorCode.MISSING_VALUE,
								reason, null, "")),
				withoutMessages(result));
	}

	/** The JSON of the node has its fields in another order. */
	@Test
	void fillGivesTheErrorsInTheOrderOfTheRequestWhenNoFieldHasItsValue() {
		NodeInput node = node(ALIAS, """
				{ "request": { "body": { "CI": "{#getTicket_1.rs.body.$.value}",
				                         "notes": [ "new", { "text": "CI {#getTicket_1.rs.body.$.value}" } ] },
				               "header": { "X-Note": "{#getTicket_1.rs.body.$.value}" },
				               "query": { "state": "{#getTicket_1.rs.body.$.value}", "page": 2 },
				               "path": { "ticketId": "{#getTicket_1.rs.body.$.value}" } },
				  "url": "https://tickets.example.com/{#getTicket_1.rs.body.$.value}/:ticketId",
				  "method": "PUT", "type": "request" }""");

		NodeFillResult result = fill(action, node, List.of(),
				new FakeRunValues().withMissing(VALUE, MissingReason.NO_PART));

		assertEquals(
				List.of(NODE + "/url MISSING_VALUE", NODE + "/request/path/ticketId MISSING_VALUE",
						NODE + "/request/query/state MISSING_VALUE", NODE + "/request/header/X-Note MISSING_VALUE",
						NODE + "/request/body/CI MISSING_VALUE", NODE + "/request/body/notes/1/text MISSING_VALUE"),
				placesOf(result));
	}

	@Test
	void fillGives1ErrorForTheFieldWhen2ReferencesOfItsTextHaveNoValue() {
		FakeRunValues values = new FakeRunValues().withMissing(VALUE, MissingReason.NO_PLACE)
			.withMissing("{#global.team}", MissingReason.NO_VARIABLE);

		NodeFillResult result = fill(action, node(ALIAS, withHeader(VALUE + " {#global.team}")), List.of(), values);

		assertOnlyError(NODE + "/request/header/X-Value", NodeErrorCode.MISSING_VALUE, result);
	}

	/** The list is 1 field, so the error does not name an element. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("listsWith2References")
	void fillGives1ErrorAtTheFieldWhen2ElementsOfItsListHaveNoValue(String path, String json) {
		FakeRunValues values = new FakeRunValues().withMissing(VALUE, MissingReason.NO_PLACE)
			.withMissing("{#global.team}", MissingReason.NO_VARIABLE);

		assertOnlyError(NODE + path, NodeErrorCode.MISSING_VALUE, fill(action, node(ALIAS, json), List.of(), values));
	}

	/** Each argument: the path of the field with the list, and the node. */
	static Stream<Arguments> listsWith2References() {
		String list = "{ \"tag\": [ \"" + VALUE + "\", \"new\", \"{#global.team}\" ] }";
		return Stream.of(arguments("/request/query/tag", postWith("\"request\": { \"query\": " + list + " }")),
				arguments("/request/body/tag", withContentType(FORM, list)));
	}

	@Test
	void fillGivesTheFirst100ErrorsWhen120FieldsHaveNoValue() {
		String body = IntStream.range(0, 120)
			.mapToObj(i -> "\"f" + i + "\": \"" + VALUE + "\"")
			.collect(Collectors.joining(", "));

		NodeFillResult result = fill(action, node(ALIAS, postWith("\"request\": { \"body\": { " + body + " } }")),
				List.of(), new FakeRunValues().withMissing(VALUE, MissingReason.NO_PLACE));

		assertEquals(IntStream.range(0, 100).mapToObj(i -> NODE + "/request/body/f" + i + " MISSING_VALUE").toList(),
				placesOf(result));
	}

	/** The position is the one of the reference, of the function or of the placeholder in the text of the expression. */
	@ParameterizedTest(name = "{0}: {2}")
	@MethodSource("incorrectExpressions")
	void fillGivesTheFieldsOfTheErrorOfTheExpressionWhenItHasNoResult(String expression, ValueAnswer answer,
			NodeErrorCode code, MissingReason reason, int position) {
		NodeInput node = node(ALIAS, operationOf("POST", "{url}/tickets",
				"\"request\": { \"body\": { \"CI\": { \"$oc_expr\": " + jsonOf(expression) + " } } }"),
				NodeConnectorFixture.aConnector("https://tickets.example.com:443").build());

		NodeFillResult result = fill(action, node, List.of(37), new FakeRunValues().withAnswer(VALUE, answer));

		assertEquals(List.of(new NodeError(ALIAS, List.of(37), NODE + "/request/body/CI/$oc_expr", code, reason, position,
				"")), withoutMessages(result));
		assertOnlyError(NODE + "/request/body/CI/$oc_expr", code, result);
	}

	/**
	 * Each argument: the expression, the answer of the run for its reference, and the code, the reason and the position of
	 * the error. The item {@code room} has no value.
	 */
	static Stream<Arguments> incorrectExpressions() {
		ValueAnswer text = new ValueAnswer.Value("hidden4711", false);
		return Stream.of(
				arguments("concat('CI ', " + VALUE + ")", new ValueAnswer.Missing(MissingReason.NO_ROUND),
						NodeErrorCode.MISSING_VALUE, MissingReason.NO_ROUND, 14),
				arguments("concat('Room ', {room})", text, NodeErrorCode.MISSING_VALUE, MissingReason.NO_ITEM, 16),
				arguments("concat('CI ', lower(" + VALUE + "))", new ValueAnswer.Value(List.of("hidden4711"), false),
						NodeErrorCode.WRONG_TYPE, null, 14),
				arguments("number(" + VALUE + ")", text, NodeErrorCode.INCORRECT_VALUE, null, 0),
				arguments("'a' == " + VALUE, new ValueAnswer.AboveLimit(ExceededLimit.TIME), NodeErrorCode.ABOVE_LIMIT,
						null, 7),
				arguments("'a' == " + VALUE, new ValueAnswer.SecretInRequest(), NodeErrorCode.SECRET_IN_REQUEST, null,
						7));
	}

	/** The position counts in the text of the expression, so the path ends with the key of this text. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("placesOfAnExpression")
	void fillGivesThePathOfTheExpressionWhenItHasAnErrorInAnotherPlace(String path, String json) {
		assertOnlyError(NODE + path + "/$oc_expr", NodeErrorCode.MISSING_VALUE, fill(action, node(ALIAS, json), List.of(),
				new FakeRunValues().withMissing(VALUE, MissingReason.NO_PLACE)));
	}

	/**
	 * Each argument: the path of the JSON value that is the expression, and the node. A list of parameters is 1 field, so
	 * only its first incorrect expression gives an error.
	 */
	static Stream<Arguments> placesOfAnExpression() {
		String list = "{ \"tag\": [ \"new\", " + EXPRESSION + ", " + EXPRESSION + " ] }";
		return Stream.of(arguments("/request/path/ticketId", withPathValue(EXPRESSION)),
				arguments("/request/query/state", postWith("\"request\": { \"query\": { \"state\": " + EXPRESSION + " } }")),
				arguments("/request/query/tag/1", postWith("\"request\": { \"query\": " + list + " }")),
				arguments("/request/body/tag/1", withContentType(FORM, list)),
				arguments("/request/header/X-Value", withHeaderValue(EXPRESSION)),
				arguments("/request/body", postWith("\"request\": { \"body\": " + EXPRESSION + " }")),
				arguments("/request/body/notes/1",
						postWith("\"request\": { \"body\": { \"notes\": [ 7, " + EXPRESSION + " ] } }")));
	}

	/** The expression has a result, so the error has no position. */
	@ParameterizedTest(name = "{0}: {2}")
	@MethodSource("resultsThatTheFieldDoesNotAccept")
	void fillGivesTheErrorAtTheFieldWhenItDoesNotAcceptTheResultOfTheExpression(String path, String json, String value,
			NodeErrorCode code) {
		NodeFillResult result = fill(action, node(ALIAS, json), List.of(37), aValue(value));

		assertEquals(List.of(new NodeError(ALIAS, List.of(37), NODE + path, code, null, null, "")),
				withoutMessages(result));
		assertOnlyError(NODE + path, code, result);
	}

	/** Each argument: the path of the field, the node, the result of the expression as JSON, and the code. */
	static Stream<Arguments> resultsThatTheFieldDoesNotAccept() {
		return Stream.of(
				arguments("/request/header/X-Value", withHeaderValue(EXPRESSION), "[ \"hidden4711\" ]",
						NodeErrorCode.WRONG_TYPE),
				arguments("/request/header/X-Value", withHeaderValue(EXPRESSION), "\"hidden4711\\n\"",
						NodeErrorCode.INCORRECT_VALUE),
				arguments("/request/path/ticketId", withPathValue(EXPRESSION), "{ \"id\": \"hidden4711\" }",
						NodeErrorCode.WRONG_TYPE),
				arguments("/request/path/ticketId", withPathValue(EXPRESSION), "\"\"", NodeErrorCode.INCORRECT_VALUE),
				arguments("/request/body", withContentType(FORM, EXPRESSION), "[ \"hidden4711\" ]",
						NodeErrorCode.WRONG_TYPE));
	}

	/** The question mark permits only a missing value, so it hides no other error of the execution data. */
	@ParameterizedTest(name = "{1} in {0}")
	@MethodSource("errorsOfTheExecutionData")
	void fillGivesTheErrorOfTheExecutionDataWhenTheRunCannotGiveTheValue(String text, NodeErrorCode code,
			ValueAnswer answer) {
		FakeRunValues values = new FakeRunValues().withAnswer(VALUE, answer).withAnswer(VALUE_OR_NULL, answer);

		assertOnlyError(NODE + "/request/header/X-Value", code,
				fill(action, node(ALIAS, withHeader(text)), List.of(), values));
	}

	/** Each argument: the text of the header, the code, and the answer of the run. */
	static Stream<Arguments> errorsOfTheExecutionData() {
		return Stream.of(VALUE, VALUE_OR_NULL, "CI " + VALUE_OR_NULL)
			.flatMap(text -> Stream.of(
					arguments(text, NodeErrorCode.SECRET_IN_REQUEST, new ValueAnswer.SecretInRequest()),
					arguments(text, NodeErrorCode.ABOVE_LIMIT, new ValueAnswer.AboveLimit(ExceededLimit.MEMORY))));
	}

	/** Only a full value of a JSON body accepts {@code null} from a reference without a question mark. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldsWithAReference")
	void fillGivesWrongTypeWhenTheValueOfAReferenceWithoutAQuestionMarkIsNull(String path, String json) {
		assertOnlyError(NODE + path, NodeErrorCode.WRONG_TYPE,
				fill(action, node(ALIAS, json), List.of(), aValue("null")));
	}

	/** Each argument: the path of the field with the reference, and the node. */
	static Stream<Arguments> fieldsWithAReference() {
		return Stream.of(arguments("/url", getOf("https://tickets.example.com/" + VALUE)),
				arguments("/contentType", withContentType(VALUE, "7")),
				arguments("/request/path/ticketId", withPath(VALUE)),
				arguments("/request/path/ticketId", withPath("T" + VALUE)),
				arguments("/request/query/state", postWith("\"request\": { \"query\": { \"state\": \"" + VALUE + "\" } }")),
				arguments("/request/header/X-Value", withHeader(VALUE)),
				arguments("/request/header/X-Value", withHeader("Team " + VALUE)),
				arguments("/request/body/note",
						postWith("\"request\": { \"body\": { \"note\": \"Ticket " + VALUE + "\" } }")),
				arguments("/request/body", withContentType("text/plain", jsonOf(VALUE))));
	}

	/** The question mark permits the missing value, but these fields need a text, a number, a truth value or an object. */
	@ParameterizedTest(name = "{0}: {1} with {2}")
	@MethodSource("fieldsWithNull")
	void fillGivesWrongTypeWhenAFieldThatNeedsAValueGetsNull(String path, String json, ValueAnswer answer) {
		assertOnlyError(NODE + path, NodeErrorCode.WRONG_TYPE, fill(action, node(ALIAS, json), List.of(),
				new FakeRunValues().withAnswer(VALUE_OR_NULL, answer)));
	}

	/**
	 * Each argument: the path of the field, the node, and the answer of the run. The expression asks for no value. The URL
	 * and the media type cannot be an expression.
	 */
	static Stream<Arguments> fieldsWithNull() {
		ValueAnswer missing = new ValueAnswer.Missing(MissingReason.NO_PLACE);
		ValueAnswer aNull = new ValueAnswer.Value(null, false);
		Stream<Arguments> references = Stream.of(missing, aNull)
			.flatMap(answer -> Stream.concat(
					Stream.of(arguments("/url", getOf(VALUE_OR_NULL), answer),
							arguments("/contentType", withContentType(VALUE_OR_NULL, "7"), answer)),
					valuesWithNull(jsonOf(VALUE_OR_NULL), answer)));
		return Stream.concat(references, valuesWithNull("{ \"$oc_expr\": \"null\" }", aNull));
	}

	private static Stream<Arguments> valuesWithNull(String value, ValueAnswer answer) {
		return Stream.of(arguments("/request/path/ticketId", withPathValue(value), answer),
				arguments("/request/body", withContentType("text/plain", value), answer),
				arguments("/request/body", withContentType(FORM, value), answer));
	}

	@ParameterizedTest(name = "{0}: {2}")
	@MethodSource("valuesWithAWrongType")
	void fillGivesWrongTypeWhenTheFieldDoesNotAcceptTheTypeOfTheValue(String path, String json, String value) {
		assertOnlyError(NODE + path, NodeErrorCode.WRONG_TYPE, fill(action, node(ALIAS, json), List.of(), aValue(value)));
	}

	/** Each argument: the path of the field, the node, and the value of the reference as JSON. */
	static Stream<Arguments> valuesWithAWrongType() {
		String list = "[ \"hidden4711\" ]";
		String object = "{ \"id\": \"hidden4711\" }";
		String query = postWith("\"request\": { \"query\": { \"state\": \"" + VALUE + "\" } }");
		String form = withContentType(FORM, "{ \"tag\": \"" + VALUE + "\" }");
		String fullForm = withContentType(FORM, jsonOf(VALUE));
		String text = withContentType("text/plain", jsonOf(VALUE));
		return Stream.of(arguments("/url", getOf(VALUE), list), arguments("/url", getOf(VALUE), object),
				arguments("/contentType", withContentType(VALUE, "7"), list),
				arguments("/contentType", withContentType(VALUE, "7"), object),
				arguments("/request/path/ticketId", withPath(VALUE), list),
				arguments("/request/path/ticketId", withPath(VALUE), object),
				arguments("/request/query/state", query, object),
				arguments("/request/query/state", query, "[ " + list + " ]"),
				arguments("/request/query/state", query, "[ 7, " + object + " ]"),
				arguments("/request/query/tag",
						postWith("\"request\": { \"query\": { \"tag\": [ \"a\", \"" + VALUE + "\" ] } }"), list),
				arguments("/request/header/X-Value", withHeader(VALUE), list),
				arguments("/request/header/X-Value", withHeader(VALUE), object),
				arguments("/request/body/tag", form, object), arguments("/request/body/tag", form, "[ " + list + " ]"),
				arguments("/request/body", fullForm, list), arguments("/request/body", fullForm, "\"hidden4711\""),
				arguments("/request/body", text, list), arguments("/request/body", text, object));
	}

	@ParameterizedTest(name = "{0}: {2}")
	@MethodSource("incorrectValues")
	void fillGivesIncorrectValueWhenTheFieldDoesNotAcceptTheValue(String path, String json, String value) {
		assertOnlyError(NODE + path, NodeErrorCode.INCORRECT_VALUE,
				fill(action, node(ALIAS, json), List.of(), new FakeRunValues().withValue(VALUE, value)));
	}

	/** Each argument: the path of the field, the node, and the text at the reference. */
	static Stream<Arguments> incorrectValues() {
		return Stream.of(arguments("/request/path/ticketId", withPath(VALUE), ""),
				arguments("/request/path/ticketId", withPath(VALUE), "."),
				arguments("/request/path/ticketId", withPath(VALUE), ".."),
				arguments("/request/path/ticketId", withPath("." + VALUE), "."),
				arguments("/request/header/X-Value", withHeader(VALUE), "hidden4711\r\nX-Admin: 1"),
				arguments("/request/header/X-Value", withHeader("Team " + VALUE), "hidden4711\nblue"),
				arguments("/request/header/X-Value", withHeader(VALUE), "hidden4711\u0000"),
				arguments("/request/header/X-Value", withHeader(VALUE), "hidden4711 €"),
				arguments("/contentType", withContentType(VALUE, "{ \"id\": 7 }"),
						"application/json; profile=\"hidden4711 €\""));
	}

	/** The number has 6 characters in JSON, and its text has 1,001 digits. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldsWithTheTextOfANumber")
	void fillGivesIncorrectValueWhenTheTextOfANumberHasMoreThan1000Digits(String path, String json) {
		assertOnlyError(NODE + path, NodeErrorCode.INCORRECT_VALUE,
				fill(action, node(ALIAS, json), List.of(), aValue("1E1000")));
	}

	/** Each argument: the path of the field that is only the reference, and the node. */
	static Stream<Arguments> fieldsWithTheTextOfANumber() {
		return Stream.of(arguments("/request/path/ticketId", withPath(VALUE)),
				arguments("/request/query/max", postWith("\"request\": { \"query\": { \"max\": \"" + VALUE + "\" } }")),
				arguments("/request/header/X-Value", withHeader(VALUE)),
				arguments("/request/body/max", withContentType(FORM, "{ \"max\": \"" + VALUE + "\" }")),
				arguments("/request/body", withContentType("text/plain", jsonOf(VALUE))));
	}

	/**
	 * The text of a number in a text with other characters has the limits of a calculation. The error is not in an
	 * expression, so it has no position.
	 */
	@Test
	void fillGivesAboveLimitWhenANumberInATextWithOtherCharactersHasMoreThan1000Digits() {
		NodeFillResult result = fill(action, node(ALIAS, withHeader("max " + VALUE)), List.of(37), aValue("1E1000"));

		assertEquals(List.of(new NodeError(ALIAS, List.of(37), NODE + "/request/header/X-Value",
				NodeErrorCode.ABOVE_LIMIT, null, null, "")), withoutMessages(result));
		assertOnlyError(NODE + "/request/header/X-Value", NodeErrorCode.ABOVE_LIMIT, result);
	}

	@ParameterizedTest(name = "{0}: {2}")
	@MethodSource("unknownFormats")
	void fillGivesUnknownFormatAtTheMediaTypeWhenTheFilledMediaTypeIsXmlOrMultipart(String path, String json,
			String mediaType) {
		assertOnlyError(NODE + path, NodeErrorCode.UNKNOWN_FORMAT,
				fill(action, node(ALIAS, json), List.of(), new FakeRunValues().withValue(VALUE, mediaType)));
	}

	/** Each argument: the path of the field with the media type, the node, and the media type. */
	static Stream<Arguments> unknownFormats() {
		String header = postWith("\"request\": { \"header\": { \"Content-Type\": \"" + VALUE
				+ "\" }, \"body\": { \"id\": \"hidden4711\" } }");
		String field = withContentType(VALUE, "{ \"id\": \"hidden4711\" }");
		return Stream.of(arguments("/contentType", field, "application/xml"),
				arguments("/contentType", field, "multipart/form-data"),
				arguments("/request/header/Content-Type", header, "text/xml"));
	}

	/** Only the fill knows that the body is a form, and a field of a form accepts no object. */
	@Test
	void fillGivesTheErrorOfAFixedBodyFieldWhenTheFilledMediaTypeGivesTheFormat() {
		NodeFillResult result = fill(action,
				node(ALIAS, withContentType(VALUE, "{ \"id\": 7, \"filter\": { \"state\": \"hidden4711\" } }")), List.of(),
				new FakeRunValues().withValue(VALUE, FORM));

		assertOnlyError(NODE + "/request/body/filter", NodeErrorCode.WRONG_TYPE, result);
	}

	/**
	 * The parameters, the headers and a form body have 10,485,760 characters or less together, and the value has 6,000,000
	 * of them. The path parameter comes before the query parameter that goes above the limit, and the header after it.
	 */
	@Test
	void fillGivesNoErrorAfterTheFieldThatGoesAboveTheSizeLimitWhenANodeRepeatsALargeValue() {
		NodeInput node = node(ALIAS, """
				{ "type": "request", "method": "POST", "url": "https://tickets.example.com/tickets/:ticketId",
				  "request": { "path": { "ticketId": "{#global.empty}" },
				               "query": { "a": "{#getTicket_1.rs.body.$.value}", "b": "{#getTicket_1.rs.body.$.value}",
				                          "c": "{#global.empty}" },
				               "header": { "X-Note": "{#global.missing}" } } }""");
		FakeRunValues values = new FakeRunValues().withValue(VALUE, "a".repeat(6_000_000))
			.withValue("{#global.empty}", "")
			.withMissing("{#global.missing}", MissingReason.NO_VARIABLE);

		NodeFillResult result = fill(action, node, List.of(), values);

		assertEquals(List.of(NODE + "/request/path/ticketId INCORRECT_VALUE", NODE + "/request/query/b INCORRECT_VALUE"),
				placesOf(result));
	}

	/** The encoded path and query of the URL have 10,485,760 characters or less alone. */
	@Test
	void fillGivesIncorrectValueAtTheUrlWhenAValueMakesTheUrlTooLong() {
		NodeFillResult result = fill(action, node(ALIAS, getOf("https://tickets.example.com/" + VALUE)), List.of(),
				new FakeRunValues().withValue(VALUE, "a".repeat(10_485_760)));

		assertOnlyError(NODE + "/url", NodeErrorCode.INCORRECT_VALUE, result);
	}

	/**
	 * The names in a body of the run come from an external system, so they are values. The error names only the body, which
	 * is the field of the workflow.
	 */
	@ParameterizedTest(name = "{0} with {1}")
	@MethodSource("formsOfTheRunWithAnIncorrectField")
	void fillGivesTheErrorAtTheBodyWithoutTheNameWhenAFieldOfTheFormOfTheRunIsIncorrect(String body, String value,
			NodeErrorCode code) {
		NodeFillResult result = fill(action, node(ALIAS, withContentType(FORM, body)), List.of(), aValue(value));

		assertOnlyError(NODE + "/request/body", code, result);
	}

	/** Each argument: the body of the node, the value of the run as JSON, and the code. */
	static Stream<Arguments> formsOfTheRunWithAnIncorrectField() {
		return Stream.of(jsonOf(VALUE), EXPRESSION)
			.flatMap(body -> Stream.of(arguments(body, "{ \"hidden4711\": { \"id\": 7 } }", NodeErrorCode.WRONG_TYPE),
					arguments(body, "{ \"id\": 7, \"hidden4711\": [ [ 7 ] ] }", NodeErrorCode.WRONG_TYPE),
					arguments(body, "{ \"hidden4711\": {}, \"id\": {} }", NodeErrorCode.WRONG_TYPE),
					arguments(body, "{ \"hidden4711\": 1E1000 }", NodeErrorCode.INCORRECT_VALUE)));
	}

	@Test
	void fillGivesTheErrorAtTheBodyWithoutTheNameWhenAFieldOfTheFormOfTheRunIsTooLarge() {
		NodeFillResult result = fill(action, node(ALIAS, withContentType(FORM, jsonOf(VALUE))), List.of(),
				new FakeRunValues().withValue(VALUE, Map.of("hidden4711", "a".repeat(10_485_760))));

		assertOnlyError(NODE + "/request/body", NodeErrorCode.INCORRECT_VALUE, result);
	}

	/** Each value has 6,000,000 characters, so only the 2 values of the text together are above the limit. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWith2LargeValues")
	void fillGivesIncorrectValueWhen2ValuesOf1TextAreTooLargeTogether(String path, String json) {
		NodeFillResult result = fill(action, node(ALIAS, json), List.of(),
				new FakeRunValues().withValue(VALUE, "a".repeat(6_000_000)));

		assertOnlyError(NODE + path, NodeErrorCode.INCORRECT_VALUE, result);
	}

	/** Each argument: the path of the field, and the node. */
	static Stream<Arguments> textsWith2LargeValues() {
		return Stream.of(arguments("/request/header/X-Value", withHeader(VALUE + VALUE)),
				arguments("/url", getOf("https://tickets.example.com/" + VALUE + VALUE)));
	}

	/** The media type goes out as a header, so it counts for the size of the request. */
	@Test
	void fillGivesIncorrectValueAtTheMediaTypeWhenItsValueIsTooLargeForAHeader() {
		NodeFillResult result = fill(action, node(ALIAS, withContentType(VALUE, "7")), List.of(),
				new FakeRunValues().withValue(VALUE, "text/plain; note=" + "a".repeat(10_485_760)));

		assertOnlyError(NODE + "/contentType", NodeErrorCode.INCORRECT_VALUE, result);
	}

	/** Such a path parameter does not go out, but the fill keeps its text. Many of them could fill the memory. */
	@Test
	void fillGivesIncorrectValueWhenThePathParametersOfTheFragmentAreTooLargeTogether() {
		NodeFillResult result = fill(action, node(ALIAS, """
				{ "type": "request", "method": "GET", "url": "https://tickets.example.com/tickets#:a:b",
				  "request": { "path": { "a": "1{#getTicket_1.rs.body.$.value}",
				                         "b": "2{#getTicket_1.rs.body.$.value}" } } }"""), List.of(),
				new FakeRunValues().withValue(VALUE, "a".repeat(6_000_000)));

		assertOnlyError(NODE + "/request/path/b", NodeErrorCode.INCORRECT_VALUE, result);
	}

	/**
	 * Only the send knows the value of the item {@code team}, but the fill keeps the text of the run. Many such fields
	 * could fill the memory, so the 2 values of 6,000,000 characters are above the limit before the send.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "path", "query", "header" })
	void fillGivesIncorrectValueWhenTheValuesOfTheRunNextToPlaceholdersAreTooLargeTogether(String part) {
		String url = "{url}/tickets" + (part.equals("path") ? "/:a/:b" : "");
		NodeInput node = node(ALIAS, operationOf("GET", url, """
				"request": { "PART": { "a": "{team} {#getTicket_1.rs.body.$.value}",
				                       "b": "{team} {#getTicket_1.rs.body.$.value}" } }""".replace("PART", part)),
				NodeConnectorFixture.aConnector("https://tickets.example.com:443").build());

		NodeFillResult result = fill(action, node, List.of(),
				new FakeRunValues().withValue(VALUE, "a".repeat(6_000_000)));

		assertOnlyError(NODE + "/request/" + part + "/b", NodeErrorCode.INCORRECT_VALUE, result);
	}

	/** The media type goes out as a header only when the node has no header {@code Content-Type}. */
	@Test
	void fillCountsTheValueOfTheRunNextToAPlaceholderInTheMediaTypeOnlyWhenItGoesOut() {
		String fields = """
				"contentType": "text/{team}; note={#getTicket_1.rs.body.$.value}",
				"request": { "header": { HEADER "X-Value": "{#getTicket_1.rs.body.$.value}" }, "body": 7 }""";
		FakeRunValues values = new FakeRunValues().withValue(VALUE, "a".repeat(6_000_000));

		NodeFillResult goesOut = fill(action, operationWith(fields.replace("HEADER", "")), List.of(), values);
		NodeFillResult isReplaced = fill(action,
				operationWith(fields.replace("HEADER", "\"Content-Type\": \"text/plain\",")), List.of(), values);

		assertOnlyError(NODE + "/request/header/X-Value", NodeErrorCode.INCORRECT_VALUE, goesOut);
		assertInstanceOf(FilledNode.class, isReplaced);
	}

	private static NodeInput operationWith(String fields) {
		return node(ALIAS, operationOf("POST", "{url}/tickets", fields),
				NodeConnectorFixture.aConnector("https://tickets.example.com:443").build());
	}

	/** A question mark gives {@code null}, which is an error too in a field that needs a value. */
	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("fieldsWithARepair")
	void fillNamesTheQuestionMarkAsARepairOnlyWhenTheFieldAcceptsAMissingValue(String json, boolean isARepair) {
		NodeFillResult missing = fill(action, node(ALIAS, json), List.of(),
				new FakeRunValues().withMissing(VALUE, MissingReason.NO_PLACE));
		NodeFillResult nullOfTheRun = fill(action, node(ALIAS, json), List.of(), aValue("null"));

		for (NodeFillResult result : List.of(missing, nullOfTheRun)) {
			String message = errorsOf(result).getFirst().message();
			assertEquals(isARepair, message.contains("question mark"), message);
		}
	}

	/** Each argument: the node, and if a question mark is a repair. */
	static Stream<Arguments> fieldsWithARepair() {
		return Stream.of(arguments(getOf(VALUE), false), arguments(withContentType(VALUE, "7"), false),
				arguments(withPath(VALUE), false), arguments(withContentType("text/plain", jsonOf(VALUE)), false),
				arguments(withContentType(FORM, jsonOf(VALUE)), false), arguments(withPath("T" + VALUE), true),
				arguments(getOf("https://tickets.example.com/" + VALUE), true), arguments(withHeader(VALUE), true),
				arguments(postWith("\"request\": { \"query\": { \"state\": \"" + VALUE + "\" } }"), true),
				arguments(withContentType(FORM, "{ \"tag\": \"" + VALUE + "\" }"), true));
	}

	/** The fields with a reference would be incorrect too: the run has no value for them. */
	@Test
	void prepareGivesOnlyTheErrorsOfTheFixedFieldsWithoutARoundWhenOtherFieldsHaveAReference() {
		NodePreparationResult result = action.prepare(node(ALIAS, """
				{ "type": "request", "method": "POST", "url": "https://tickets.example.com/:id/:ticketId",
				  "request": { "path": { "id": "", "ticketId": "{#getTicket_1.rs.body.$.value}" },
				               "query": { "filter": { "$oc_expr": "{#getTicket_1.rs.body.$.value}" }, "sort": {} },
				               "header": { "X-Team": "{#getTicket_1.rs.body.$.value}\\r\\n", "X-Note": [] } } }"""));

		assertEquals(
				List.of(new NodeError(ALIAS, List.of(), NODE + "/request/path/id", NodeErrorCode.INCORRECT_VALUE, null,
						null, ""),
						new NodeError(ALIAS, List.of(), NODE + "/request/query/sort", NodeErrorCode.WRONG_TYPE, null,
								null, ""),
						new NodeError(ALIAS, List.of(), NODE + "/request/header/X-Note", NodeErrorCode.WRONG_TYPE, null,
								null, "")),
				withoutMessages(result));
	}

	@Test
	void prepareGivesUnknownFormatWhenTheFixedMediaTypeIsXmlAndTheBodyHasAReference() {
		NodePreparationResult result = action
			.prepare(node(ALIAS, withContentType("application/xml", "{ \"id\": \"" + VALUE + "\" }")));

		assertOnlyError(NODE + "/contentType", NodeErrorCode.UNKNOWN_FORMAT, result);
	}

	/** The preparation finds each reference to a secret global variable, so such a value is an error of the engine. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"{#global.token}\"", "\"Bearer {#global.token}\"",
			"{ \"$oc_expr\": \"concat('Bearer ', {#global.token})\" }" })
	void fillThrowsIllegalStateExceptionWithoutTheValueWhenAValueHasTheSecretMark(String header) {
		String secret = "Secret-" + UUID.randomUUID();
		PreparedNode prepared = preparedOperation(action,
				node(ALIAS, postWith("\"request\": { \"header\": { \"Authorization\": " + header + " } }")));
		FakeRunValues values = new FakeRunValues().withSecret("{#global.token}", secret);

		IllegalStateException failure = assertThrowsExactly(IllegalStateException.class,
				() -> action.fill(prepared, List.of(), values, noElementForm(), Optional.empty()));

		assertFalse(withItsCauses(failure).contains(secret), "the value in the exception");
	}

	/** @param json the value at {@link #VALUE}, as JSON */
	private static FakeRunValues aValue(String json) {
		return new FakeRunValues().withValue(VALUE, valueOf(json));
	}

	/** @return a {@code request} node with the text as the header {@code X-Value} */
	private static String withHeader(String value) {
		return withHeaderValue(jsonOf(value));
	}

	/** @param json the value of the header {@code X-Value} as JSON */
	private static String withHeaderValue(String json) {
		return postWith("\"request\": { \"header\": { \"X-Value\": " + json + " } }");
	}

	/** @return a {@code request} node with the text as the path parameter {@code ticketId} */
	private static String withPath(String value) {
		return withPathValue(jsonOf(value));
	}

	/** @param json the value of the path parameter {@code ticketId} as JSON */
	private static String withPathValue(String json) {
		return """
				{ "type": "request", "method": "GET", "url": "https://tickets.example.com/tickets/:ticketId",
				  "request": { "path": { "ticketId": %s } } }""".formatted(json);
	}

	/** @param body the body of the node as JSON */
	private static String withContentType(String contentType, String body) {
		return postWith("\"contentType\": " + jsonOf(contentType) + ", \"request\": { \"body\": " + body + " }");
	}

	/** @return the errors with an empty text as the message, because only the cause and the repair are free in it */
	private static List<NodeError> withoutMessages(Object result) {
		return errorsOf(result).stream()
			.map(error -> new NodeError(error.alias(), error.round(), error.path(), error.code(), error.reason(),
					error.position(), ""))
			.toList();
	}

	/** The class and the message of the exception and of each of its causes, as a log shows them. */
	private static String withItsCauses(Throwable failure) {
		StringWriter text = new StringWriter();
		failure.printStackTrace(new PrintWriter(text, true));
		return text.toString();
	}

}
