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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.RunStart;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptOutcome.Limit;
import io.opencelium.execution.script.ScriptRunner;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine.Run;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.RequestFixture;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.placesOf;
import static io.opencelium.execution.testsupport.fake.FakeRunScriptEngine.returning;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.noElementForm;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.fill;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.scriptOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.scriptsIn;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The fill runs each script that gives a value of the request, and the request has its result.
 * <ul>
 * <li>A value of a JSON body keeps the JSON type of the result. Each other field takes the result as it takes the result of
 * an expression: a list gives more than 1 query parameter, and a full parameter or header with {@code null} does not go
 * out.</li>
 * <li>A result is only data: the action reads no reference, no placeholder, no {@code :name} and no script in it.</li>
 * <li>The code gets its inputs with the JSON types of the run. A placeholder in an input is only text.</li>
 * <li>Each script runs 1 time in a fill, and again in the next execution of the node.</li>
 * <li>An incorrect input has the error at its full place, and the script does not start then. A script without a value has
 * the error at the script: {@code script-failed} with the line and the error name, {@code wrong-result}, or
 * {@code above-limit} with the setting key. After a script above a limit, no other script of the node starts.</li>
 * <li>A field that does not accept a result has the error at the field, as for an expression. The other fields give their
 * errors too.</li>
 * </ul>
 * A fake script engine gives the outcome of each script, and it reads no JavaScript. No error shows a code, an input or a
 * result: the incorrect ones have the text {@code hidden4711}. {@link NodeUrlScriptTest} has the script as {@code url}, and
 * {@link NodePagingScriptTest} has the send.
 */
class NodeFillScriptTest {

	private static final String ALIAS = "updateTicket_1";

	private static final String NODE = "/draft/nodes/updateTicket_1";

	private static final String TICKETS = "https://tickets.example.com/tickets";

	private static final String VALUE = "{#getTicket_1.rs.body.$.value}";

	private static final String VALUE_OR_NULL = "{#getTicket_1.rs.body.$.value?}";

	private static final String FORM = "application/x-www-form-urlencoded";

	private static final List<Integer> ROUND = List.of(37);

	/** The code has 3 lines. */
	private static final String CODE = "const ticket = 'hidden4711';\n\nreturn ticket.owner.name;";

	private static final String SCRIPT = scriptOf(CODE, "{}");

	private static final String SCRIPT_WITH_THE_VALUE = scriptOf(CODE, "{ \"title\": \"" + VALUE + "\" }");

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "4711", "\"4711\"", "12.5", "true", "null", "\"\"", "[ 7, [ \"blue\", null ] ]",
			"{ \"id\": 4711, \"tags\": [] }" })
	void fillKeepsTheJsonTypeOfTheResultWhenABodyValueIsAScript(String result) {
		String body = requestOf(postWith("\"request\": { \"body\": { \"ticket\": { \"CI\": " + SCRIPT
				+ " }, \"notes\": [ 1, " + SCRIPT + " ] } }"), result).body();

		assertEquals(valueOf("{ \"ticket\": { \"CI\": " + result + " }, \"notes\": [ 1, " + result + " ] }"),
				valueOf(body));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "4711", "\"4711\"", "null", "[ 7 ]", "{ \"id\": 4711 }" })
	void fillGivesTheResultAsTheBodyWhenTheFullJsonBodyIsAScript(String result) {
		String body = requestOf(postWith("\"request\": { \"body\": " + SCRIPT + " }"), result).body();

		assertEquals(valueOf(result), valueOf(body));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("forms")
	void fillGivesTheFormBodyOfTheResultWhenTheFormatIsAForm(String body, String result, String expected) {
		assertEquals(expected, requestOf(withContentType(FORM, body), result).body());
	}

	/** Each argument: the body of the node, the result as JSON, and the body of the request. */
	static Stream<Arguments> forms() {
		String field = "{ \"tag\": " + SCRIPT + ", \"id\": 7 }";
		return Stream.of(arguments(field, "\"a b&c\"", "tag=a+b%26c&id=7"),
				arguments(field, "[ \"blue\", null, 5 ]", "tag=blue&tag=5&id=7"), arguments(field, "null", "id=7"),
				arguments("{ \"tag\": [ \"blue\", " + SCRIPT + ", 7 ] }", "\"a b\"", "tag=blue&tag=a+b&tag=7"),
				arguments(SCRIPT, "{ \"subject\": \"Router 7\", \"tags\": [ \"a\", \"b\" ], \"room\": null }",
						"subject=Router+7&tags=a&tags=b"));
	}

	/** JavaScript writes a large number and a small number with an exponent. */
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "4711, 4711", "1e+21, 1000000000000000000000", "1e-7, 0.0000001", "true, true",
			"\"Router 7\", Router 7" })
	void fillGivesTheTextOfTheResultWhenAFullTextBodyOrAHeaderIsAScript(String result, String expected) {
		PreparedRequest request = requestOf(postWith("\"contentType\": \"text/plain\", \"request\": { "
				+ "\"header\": { \"X-Value\": " + SCRIPT + " }, \"body\": " + SCRIPT + " }"), result);

		assertAll(() -> assertEquals(expected, request.headers().get("X-Value")),
				() -> assertEquals(expected, request.body()));
	}

	@ParameterizedTest(name = "{0} with {1}")
	@MethodSource("queryValues")
	void fillGivesTheParametersOfTheResultWhenAQueryParameterHasAScript(String state, String result, String expected) {
		PreparedRequest request = requestOf(postWith("\"request\": { \"query\": { \"state\": " + state + " } }"),
				result);

		assertEquals(TICKETS + expected, request.uri().toString());
	}

	/** Each argument: the value of the query parameter and the result, as JSON, and the query of the request. */
	static Stream<Arguments> queryValues() {
		return Stream.of(arguments(SCRIPT, "\"new & open\"", "?state=new%20%26%20open"),
				arguments(SCRIPT, "4711", "?state=4711"), arguments(SCRIPT, "false", "?state=false"),
				arguments(SCRIPT, "[ \"new\", 7, null ]", "?state=new&state=7"), arguments(SCRIPT, "null", ""),
				arguments(SCRIPT, "[]", ""),
				arguments("[ \"new\", " + SCRIPT + ", 7 ]", "\"in work\"", "?state=new&state=in%20work&state=7"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("pathValues")
	void fillEncodesTheResultAs1PartOfThePathWhenAPathParameterIsAScript(String result, String expected) {
		assertEquals(TICKETS + "/" + expected, requestOf(withPath(SCRIPT), result).uri().toString());
	}

	/** Each argument: the result as JSON, and its part of the path. */
	static Stream<Arguments> pathValues() {
		return Stream.of(arguments("4711", "4711"), arguments("\"a/b?c#d\"", "a%2Fb%3Fc%23d"),
				arguments("\"../admin\"", "..%2Fadmin"));
	}

	@Test
	void fillGivesNoHeaderWhenTheScriptOfAHeaderReturnsNull() {
		PreparedRequest request = requestOf(
				postWith("\"request\": { \"header\": { \"X-Room\": " + SCRIPT + ", \"X-Team\": \"blue\" } }"), "null");

		assertAll(() -> assertFalse(request.headers().containsKey("X-Room"), "the header without a value"),
				() -> assertEquals("blue", request.headers().get("X-Team")));
	}

	@Test
	void fillGivesTheBodyInTheFormatOfTheResultWhenTheHeaderContentTypeIsAScript() {
		PreparedRequest request = requestOf(postWith("\"request\": { \"header\": { \"Content-Type\": " + SCRIPT
				+ " }, \"body\": { \"id\": 7, \"tags\": [ \"a\", \"b\" ] } }"), jsonOf(FORM));

		assertEquals("id=7&tags=a&tags=b", request.body());
	}

	/** The path and the query are compared after their decoding. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{token}", "\\{token}", "{#global.limit}", "{##global.limit}", "{url} :ticketId {",
			"{ \"$oc_expr\": \"1 == 1\" }" })
	void fillKeepsTheTextOfTheResultInEachFieldWhenItHasTheFormOfAPlaceholderOrOfAReference(String text) {
		PreparedRequest request = requestOf("""
				{ "type": "request", "method": "POST", "url": "https://tickets.example.com/tickets/:ticketId",
				  "request": { "path": { "ticketId": SCRIPT }, "query": { "note": SCRIPT },
				               "header": { "X-Note": SCRIPT }, "body": { "note": SCRIPT } } }"""
			.replace("SCRIPT", SCRIPT), jsonOf(text));

		assertAll(() -> assertEquals("/tickets/" + text, request.uri().getPath()),
				() -> assertEquals("note=" + text, request.uri().getQuery()),
				() -> assertEquals(text, request.headers().get("X-Note")),
				() -> assertEquals(Map.of("note", text), valueOf(request.body())));
	}

	/** The code can return an object with each key, and the action does not run a script in it. */
	@Test
	void fillKeepsAnObjectOfTheResultWhenItHasTheFormOfAnExpressionOrOfAScript() {
		String object = "{ \"count\": { \"$oc_expr\": \"1 == 1\" }, \"id\": " + scriptOf("return 6;", "{}") + " }";
		FakeRunScriptEngine engine = returning(object);

		String body = requestOf(node(ALIAS, postWith("\"request\": { \"body\": { \"ticket\": " + SCRIPT + " } }")),
				new FakeRunValues(), engine).body();

		assertEquals(valueOf("{ \"ticket\": " + object + " }"), valueOf(body));
		assertEquals(List.of(CODE), codesOf(engine));
	}

	@Test
	void fillGivesTheCodeEachInputWithItsJsonTypeWhenAScriptOfABodyHasInputs() {
		FakeRunScriptEngine engine = returning("5");
		String script = scriptOf(CODE, """
				{ "tickets": "{#getTicket_1.rs.body.$.value}", "text": "Tickets {#getTicket_1.rs.body.$.value}",
				  "isLimit": { "$oc_expr": "{#global.limit} == 50" }, "id": "{#global.id}", "team": "{team}",
				  "filter": { "states": [ "new", 7, true, "{#global.limit}" ], "owner": null } }""");
		FakeRunValues values = aValue("[ 1, 2 ]").withValue("{#global.limit}", 50)
			.withValue("{#global.id}", valueOf("9007199254740993"));

		requestOf(node(ALIAS, postWith("\"request\": { \"body\": { \"count\": " + script + " } }")), values, engine);

		assertEquals(valueOf("""
				{ "tickets": [ 1, 2 ], "text": "Tickets [1,2]", "isLimit": true, "id": "9007199254740993",
				  "team": "{team}", "filter": { "states": [ "new", 7, true, 50 ], "owner": null } }"""),
				inputsOf(engine));
	}

	/** An expression in an input gives the value of a public item. In a text, the same characters are only text. */
	@Test
	void fillGivesTheCodeTheTextOfAPlaceholderWhenTheNodeIsAnOperationNode() {
		FakeRunScriptEngine engine = returning("5");
		String script = scriptOf(CODE, "{ \"team\": \"{team}\", \"base\": { \"$oc_expr\": \"{url}\" } }");
		NodeInput node = anOperation("\"request\": { \"body\": { \"count\": " + script + " } }");

		NodeFillResult result = fill(action, node, ROUND, new FakeRunValues().withValue("{url}", TICKETS), engine);

		assertInstanceOf(FilledNode.class, result);
		assertEquals(Map.of("team", "{team}", "base", TICKETS), inputsOf(engine));
	}

	@Test
	void fillGivesTheCodeNullWhenAnInputPermitsAMissingValue() {
		FakeRunScriptEngine engine = returning("5");
		String script = scriptOf(CODE, "{ \"title\": \"" + VALUE_OR_NULL + "\" }");

		requestOf(node(ALIAS, postWith("\"request\": { \"body\": { \"count\": " + script + " } }")),
				new FakeRunValues().withMissing(VALUE_OR_NULL, MissingReason.NO_PLACE), engine);

		assertEquals(valueOf("{ \"title\": null }"), inputsOf(engine));
	}

	/** Each place has a code of its own, and the result of each code is its text. */
	@Test
	void fillRunsEachScriptOneTimeWhenEachPartOfTheRequestHasAScript() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(code -> new ScriptOutcome.Returned(jsonOf(code)));
		String json = """
				{ "type": "request", "method": "POST", "url": "https://tickets.example.com/tickets/:ticketId",
				  "request": { "path": { "ticketId": PATH }, "query": { "note": QUERY }, "header": { "X-Note": HEADER },
				               "body": { "note": BODY } } }""".replace("PATH", scriptOf("path", "{}"))
			.replace("QUERY", scriptOf("query", "{}"))
			.replace("HEADER", scriptOf("header", "{}"))
			.replace("BODY", scriptOf("body", "{}"));

		PreparedRequest request = requestOf(node(ALIAS, json), new FakeRunValues(), engine);

		assertAll(() -> assertEquals(TICKETS + "/path?note=query", request.uri().toString()),
				() -> assertEquals("header", request.headers().get("X-Note")),
				() -> assertEquals(Map.of("note", "body"), valueOf(request.body())),
				() -> assertEquals(List.of("body", "header", "path", "query"),
						codesOf(engine).stream().sorted().toList()));
	}

	@Test
	void fillRunsTheScriptAgainWithTheValuesOfTheRoundWhenAPreparedNodeExecutesIn2Rounds() {
		FakeRunScriptEngine engine = returning("5");
		PreparedNode prepared = preparedOperation(action,
				node(ALIAS, postWith("\"request\": { \"body\": { \"count\": " + SCRIPT_WITH_THE_VALUE + " } }")));
		Optional<ScriptRunner> scripts = scriptsIn(engine);

		NodeFillResult first = action.fill(prepared, List.of(37, 0), aValue("\"Printer\""), noElementForm(), scripts);
		NodeFillResult second = action.fill(prepared, List.of(37, 1), aValue("\"Router\""), noElementForm(), scripts);

		assertAll(() -> assertInstanceOf(FilledNode.class, first), () -> assertInstanceOf(FilledNode.class, second),
				() -> assertEquals(List.of(Map.of("title", "Printer"), Map.of("title", "Router")),
						engine.runs().stream().map(run -> valueOf(run.inputs())).toList()));
	}

	/** A header goes out as a text, so a later node reads a text. */
	@Test
	void fillGivesTheResultAtThePlaceOfTheScriptInTheFilledRequestWhenALaterNodeCanReadIt() {
		String json = """
				{ "type": "request", "method": "POST", "url": "https://tickets.example.com/tickets/:ticketId",
				  "request": { "path": { "ticketId": SCRIPT }, "query": { "page": SCRIPT }, "header": { "X-Id": SCRIPT },
				               "body": { "id": SCRIPT, "ids": [ 1, SCRIPT ], "note": "{token}" } } }"""
			.replace("SCRIPT", SCRIPT);

		FilledRequestNode filled = filledNode(node(ALIAS, json), new FakeRunValues(), returning("4711"));

		assertEquals(valueOf("""
				{ "path": { "ticketId": 4711 }, "query": { "page": 4711 }, "header": { "X-Id": "4711" },
				  "body": { "id": 4711, "ids": [ 1, 4711 ], "note": "{token}" } }"""),
				valueOf(jsonOf(filled.filledRequest().parts())));
	}

	/** The execution data refuse a question with a reference that the start of the run did not name. */
	@Test
	void fillGetsEachInputFromTheRunWhenTheRunStartsWithTheReferencesOfThePreparedNode() {
		String script = scriptOf(CODE, """
				{ "title": "Ticket {#getTicket_1.rs.body.$.title}",
				  "isLimit": { "$oc_expr": "{#global.limit} == {#getTicket_1.rs.body.$.count}" } }""");
		PreparedNode prepared = preparedOperation(action,
				node(ALIAS, postWith("\"request\": { \"header\": { \"X-Note\": " + script + " } }")));
		FakeRunScriptEngine engine = returning("5");
		RunStart start = new RunStart(RunFixture.DEFAULT_LIMITS, List.of(new Step("getTicket_1"), new Step(ALIAS)),
				Map.of(ALIAS, prepared.references()), Map.of(), Optional.empty(), Map.of("limit", 100), Map.of(),
				Map.of());
		try (ExecutionData data = new ExecutionData(EVALUATION_THREADS, start)) {
			data.nodeEnded("getTicket_1", List.of(), RequestFixture.request("{}"),
					ResponseFixture.json("{ \"title\": \"Printer\", \"count\": 100 }"));

			NodeFillResult result = action.fill(prepared, List.of(), data.viewOf(ALIAS, List.of()), noElementForm(),
					scriptsIn(engine));

			assertInstanceOf(FilledNode.class, result);
			assertEquals(Map.of("title", "Ticket Printer", "isLimit", true), inputsOf(engine));
		}
	}

	/** The send asks for the secret. The script gives another header and the body. */
	@Test
	void fillRunsEachScriptOneTimeAndAsksForNoSecretWhenAnotherHeaderHasASecretGlobalVariable() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(code -> new ScriptOutcome.Returned(jsonOf(code)));
		FakeRunValues values = new FakeRunValues();
		String json = postWith("""
				"request": { "header": { "Authorization": "Bearer {#global.token}", "X-Note": HEADER },
				             "body": { "note": BODY } }""".replace("HEADER", scriptOf("header", "{}"))
			.replace("BODY", scriptOf("body", "{}")));

		NodeFillResult result = fill(action,
				withSecretVariable(node(ALIAS, json), "token", "https://tickets.example.com:443"), ROUND, values, engine);

		assertInstanceOf(FilledNode.class, result);
		assertEquals(List.of("body", "header"), codesOf(engine).stream().sorted().toList());
		assertEquals(List.of(), values.questions());
	}

	@Test
	void fillGivesTheRequestWhenTheRunHasNoScriptEngineAndTheNodeHasNoScript() {
		PreparedNode prepared = preparedOperation(action,
				node(ALIAS, postWith("\"request\": { \"body\": { \"title\": \"" + VALUE + "\" } }")));

		NodeFillResult result = action.fill(prepared, ROUND, aValue("\"Printer\""), noElementForm(), Optional.empty());

		assertEquals(Map.of("title", "Printer"),
				valueOf(assertInstanceOf(FilledRequestNode.class, result).request().body()));
	}

	/** Only the fill knows the result of a script, so the preparation has no error for the field of the script. */
	@Test
	void prepareGivesOnlyTheErrorsOfTheFixedFieldsWhenOtherFieldsHaveAScript() {
		NodePreparationResult result = action.prepare(node(ALIAS, """
				{ "type": "request", "method": "POST", "url": "https://tickets.example.com/:id/:ticketId",
				  "request": { "path": { "id": "", "ticketId": SCRIPT }, "query": { "filter": SCRIPT, "sort": {} },
				               "header": { "X-Team": SCRIPT, "X-Note": [] }, "body": SCRIPT } }"""
			.replace("SCRIPT", SCRIPT)));

		assertEquals(List.of(NODE + "/request/path/id INCORRECT_VALUE", NODE + "/request/query/sort WRONG_TYPE",
				NODE + "/request/header/X-Note WRONG_TYPE"), placesOf(result));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("placesOfAScript")
	void fillGivesTheErrorAtTheFullPlaceOfTheInputAndStartsNoScriptWhenTheInputHasNoValue(String path, NodeInput node) {
		FakeRunScriptEngine engine = returning("5");

		NodeFillResult result = fill(action, node, ROUND,
				new FakeRunValues().withMissing(VALUE, MissingReason.NO_PLACE), engine);

		assertOnlyError(NODE + path + "/$oc_script/inputs/title", NodeErrorCode.MISSING_VALUE, result);
		assertEquals(Set.of(missing(path + "/$oc_script/inputs/title", null)), withoutMessages(result));
		assertEquals(List.of(), engine.runs());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("placesOfAScript")
	void fillGivesScriptFailedWithTheLineAndTheErrorNameAtTheScriptWhenItsCodeStopsWithAnError(String path,
			NodeInput node) {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.Failed("TypeError", 3));

		NodeFillResult result = fill(action, node, ROUND, aValue("\"hidden4711\""), engine);

		assertOnlyError(NODE + path + "/$oc_script", NodeErrorCode.SCRIPT_FAILED, result);
		assertEquals(Set.of(new NodeError(ALIAS, ROUND, NODE + path + "/$oc_script", NodeErrorCode.SCRIPT_FAILED, null,
				null, 3, "TypeError", "", null)), withoutMessages(result));
		assertEquals(1, engine.runs().size(), "the runs of the script");
	}

	/** Each argument: the path of the script in the node, and the node. The script has the input {@code title}. */
	static Stream<Arguments> placesOfAScript() {
		String script = SCRIPT_WITH_THE_VALUE;
		return Stream.of(arguments("/request/path/ticketId", node(ALIAS, withPath(script))),
				arguments("/request/query/state",
						node(ALIAS, postWith("\"request\": { \"query\": { \"state\": " + script + " } }"))),
				arguments("/request/query/tag/1",
						node(ALIAS, postWith("\"request\": { \"query\": { \"tag\": [ \"blue\", " + script + " ] } }"))),
				arguments("/request/header/X-Value", node(ALIAS, withHeader(script))),
				arguments("/request/header/Content-Type",
						node(ALIAS,
								postWith("\"request\": { \"header\": { \"Content-Type\": " + script
										+ " }, \"body\": { \"id\": 7 } }"))),
				arguments("/request/body", node(ALIAS, postWith("\"request\": { \"body\": " + script + " }"))),
				arguments("/request/body/a~1b/1/id",
						node(ALIAS,
								postWith("\"request\": { \"body\": { \"a/b\": [ 1, { \"id\": " + script + " } ] } }"))),
				arguments("/request/body/tag", node(ALIAS, withContentType(FORM, "{ \"tag\": " + script + " }"))),
				arguments("/request/body/tag/1",
						node(ALIAS, withContentType(FORM, "{ \"tag\": [ \"blue\", " + script + " ] }"))),
				arguments("/request/body", node(ALIAS, withContentType("text/plain", script))),
				arguments("/request/body/count", anOperation("\"request\": { \"body\": { \"count\": " + script + " } }")));
	}

	/** The code gets a large number as a text. The number has 6 characters in the response, and its text has 1,001 digits. */
	@Test
	void fillGivesIncorrectValueAtTheInputAndStartsNoScriptWhenANumberOfTheRunHasMoreThan1000Digits() {
		FakeRunScriptEngine engine = returning("5");

		NodeFillResult result = fill(action,
				node(ALIAS, postWith("\"request\": { \"body\": { \"count\": " + SCRIPT_WITH_THE_VALUE + " } }")), ROUND,
				aValue("1E1000"), engine);

		assertOnlyError(NODE + "/request/body/count/$oc_script/inputs/title", NodeErrorCode.INCORRECT_VALUE, result);
		assertEquals(ROUND, errorsOf(result).getFirst().round());
		assertEquals(List.of(), engine.runs());
	}

	/** The position counts in the text of the expression, so the path ends with the key of this text. */
	@Test
	void fillGivesTheErrorOfEachInputWhen2InputsOfAScriptHaveNoValue() {
		FakeRunScriptEngine engine = returning("5");
		String script = scriptOf(CODE, """
				{ "title": "Ticket {#getTicket_1.rs.body.$.value}", "limit": 50,
				  "filter": { "titles": [ 7, { "$oc_expr": "concat('CI ', {#getTicket_1.rs.body.$.value})" } ] } }""");

		NodeFillResult result = fill(action,
				node(ALIAS, postWith("\"request\": { \"body\": { \"count\": " + script + " } }")), ROUND,
				new FakeRunValues().withMissing(VALUE, MissingReason.NO_PLACE), engine);

		String inputs = "/request/body/count/$oc_script/inputs";
		assertEquals(Set.of(missing(inputs + "/title", null), missing(inputs + "/filter/titles/1/$oc_expr", 14)),
				withoutMessages(result));
		assertEquals(List.of(), engine.runs());
	}

	@Test
	void fillGivesWrongResultAtTheScriptWhenItsCodeReturnsNoValue() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.WrongResult());

		NodeFillResult result = fill(action, node(ALIAS, withHeader(SCRIPT)), ROUND, new FakeRunValues(), engine);

		assertOnlyError(NODE + "/request/header/X-Value/$oc_script", NodeErrorCode.WRONG_RESULT, result);
		assertEquals(ROUND, errorsOf(result).getFirst().round());
		assertEquals(1, engine.runs().size(), "the runs of the script");
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "TIME, 5, runs.max-script-seconds", "MEMORY, 128, runs.max-script-memory-mb",
			"PROCESS_MEMORY, 96, process" })
	void fillGivesAboveLimitWithTheLimitAtTheScriptWhenTheScriptIsAboveALimit(Limit limit, int value, String name) {
		NodeFillResult result = fill(action, node(ALIAS, withHeader(SCRIPT)), ROUND, new FakeRunValues(),
				FakeRunScriptEngine.thatRuns(new ScriptOutcome.AboveLimit(limit, value)));

		assertOnlyError(NODE + "/request/header/X-Value/$oc_script", NodeErrorCode.ABOVE_LIMIT, result);
		String message = errorsOf(result).getFirst().message();
		assertAll(() -> assertEquals(ROUND, errorsOf(result).getFirst().round()),
				() -> assertTrue(message.contains(name), "\"" + name + "\" is not in the message: " + message),
				() -> assertTrue(message.contains(String.valueOf(value)), "the limit is not in the message: " + message));
	}

	/** The scripts have 2 different causes, and the header and the parameter have their errors without a script. */
	@Test
	void fillGivesTheErrorOfEachFieldWhen2ScriptsAnd2OtherFieldsAreIncorrect() {
		FakeRunScriptEngine engine = FakeRunScriptEngine
			.thatRuns(code -> code.equals("name") ? new ScriptOutcome.Failed("ReferenceError", 1)
					: new ScriptOutcome.WrongResult());
		String json = postWith("""
				"request": { "query": { "state": STATE, "filter": "{#global.object}" },
				             "header": { "X-Value": "{#getTicket_1.rs.body.$.value}" },
				             "body": { "name": NAME, "id": 7 } }""".replace("STATE", scriptOf("state", "{}"))
			.replace("NAME", scriptOf("name", "{}")));

		NodeFillResult result = fill(action, node(ALIAS, json), ROUND,
				new FakeRunValues().withMissing(VALUE, MissingReason.NO_PLACE)
					.withValue("{#global.object}", Map.of("id", HIDDEN)),
				engine);

		assertEquals(Set.of(NODE + "/request/query/state/$oc_script WRONG_RESULT",
				NODE + "/request/query/filter WRONG_TYPE", NODE + "/request/header/X-Value MISSING_VALUE",
				NODE + "/request/body/name/$oc_script SCRIPT_FAILED"), Set.copyOf(placesOf(result)));
		assertEquals(4, errorsOf(result).size(), "the number of the errors");
		assertFalse(result.toString().contains(HIDDEN), "a value of the run in " + result);
	}

	/** Which of the 4 scripts starts first is free. The header without a script still has its error. */
	@Test
	void fillStartsNoOtherScriptButExaminesTheOtherFieldsWhenAScriptIsAboveALimit() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.AboveLimit(Limit.TIME, 5));
		String json = postWith("""
				"request": { "query": { "state": SCRIPT },
				             "header": { "X-Note": SCRIPT, "X-Value": "{#getTicket_1.rs.body.$.value}" },
				             "body": { "count": SCRIPT, "ids": [ SCRIPT ] } }""".replace("SCRIPT", SCRIPT));

		NodeFillResult result = fill(action, node(ALIAS, json), ROUND,
				new FakeRunValues().withMissing(VALUE, MissingReason.NO_PLACE), engine);

		Map<NodeErrorCode, List<String>> paths = errorsOf(result).stream()
			.collect(Collectors.groupingBy(NodeError::code, Collectors.mapping(NodeError::path, Collectors.toList())));
		assertEquals(Set.of(NodeErrorCode.ABOVE_LIMIT, NodeErrorCode.MISSING_VALUE), paths.keySet());
		assertAll(() -> assertEquals(1, engine.runs().size(), "the scripts that started"),
				() -> assertEquals(1, paths.get(NodeErrorCode.ABOVE_LIMIT).size(), "the errors of the scripts"),
				() -> assertTrue(paths.get(NodeErrorCode.ABOVE_LIMIT).getFirst().endsWith("/$oc_script"),
						"the path " + paths.get(NodeErrorCode.ABOVE_LIMIT)),
				() -> assertEquals(List.of(NODE + "/request/header/X-Value"), paths.get(NodeErrorCode.MISSING_VALUE)));
	}

	/** The limit stops the scripts of 1 execution only, so the next execution runs its script. */
	@Test
	void fillRunsTheScriptOfTheNextExecutionWhenAnEarlierExecutionHadAScriptAboveALimit() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.AboveLimit(Limit.TIME, 5));
		PreparedNode prepared = preparedOperation(action, node(ALIAS, withHeader(SCRIPT)));
		Optional<ScriptRunner> scripts = scriptsIn(engine);

		NodeFillResult first = action.fill(prepared, List.of(0), new FakeRunValues(), noElementForm(), scripts);
		NodeFillResult second = action.fill(prepared, List.of(1), new FakeRunValues(), noElementForm(), scripts);

		String expected = NODE + "/request/header/X-Value/$oc_script ABOVE_LIMIT";
		assertAll(() -> assertEquals(List.of(expected), placesOf(first)),
				() -> assertEquals(List.of(expected), placesOf(second)),
				() -> assertEquals(2, engine.runs().size(), "the scripts that started"));
	}

	@ParameterizedTest(name = "{0} {1}: {3}")
	@MethodSource("refusedResults")
	void fillGivesTheErrorAtTheFieldWhenTheFieldDoesNotAcceptTheResult(NodeErrorCode code, String path, String json,
			String result) {
		NodeFillResult filled = fill(action, node(ALIAS, json), ROUND, new FakeRunValues(), returning(result));

		assertOnlyError(NODE + path, code, filled);
		assertEquals(ROUND, errorsOf(filled).getFirst().round());
	}

	/** Each argument: the code, the path of the field, the node, and the result as JSON. */
	static Stream<Arguments> refusedResults() {
		String list = "[ \"hidden4711\" ]";
		String object = "{ \"id\": \"hidden4711\" }";
		String query = postWith("\"request\": { \"query\": { \"state\": " + SCRIPT + " } }");
		String formField = withContentType(FORM, "{ \"tag\": " + SCRIPT + " }");
		String form = withContentType(FORM, SCRIPT);
		String text = withContentType("text/plain", SCRIPT);
		String mediaType = postWith(
				"\"request\": { \"header\": { \"Content-Type\": " + SCRIPT + " }, \"body\": { \"id\": 7 } }");
		return Stream.concat(
				Stream.of(arguments("/request/path/ticketId", withPath(SCRIPT), "null"),
						arguments("/request/path/ticketId", withPath(SCRIPT), list),
						arguments("/request/query/state", query, object),
						arguments("/request/query/state", query, "[ " + list + " ]"),
						arguments("/request/header/X-Value", withHeader(SCRIPT), list),
						arguments("/request/header/X-Value", withHeader(SCRIPT), object),
						arguments("/request/body/tag", formField, object), arguments("/request/body", form, list),
						arguments("/request/body", form, "null"),
						arguments("/request/body", form, "{ \"hidden4711\": { \"id\": 7 } }"),
						arguments("/request/body", text, "null"), arguments("/request/body", text, object))
					.map(each -> withTheCode(NodeErrorCode.WRONG_TYPE, each)),
				Stream.concat(
						Stream.of(arguments("/request/path/ticketId", withPath(SCRIPT), "\"\""),
								arguments("/request/path/ticketId", withPath(SCRIPT), "\"..\""),
								arguments("/request/header/X-Value", withHeader(SCRIPT), "\"hidden4711\\r\\nX-Admin: 1\""),
								arguments("/request/header/X-Value", withHeader(SCRIPT), "\"hidden4711 €\""))
							.map(each -> withTheCode(NodeErrorCode.INCORRECT_VALUE, each)),
						Stream.of(arguments("/request/header/Content-Type", mediaType, "\"application/xml\""))
							.map(each -> withTheCode(NodeErrorCode.UNKNOWN_FORMAT, each))));
	}

	/** The parameters, the headers and a form body have 10,485,760 characters or less together. */
	@Test
	void fillGivesIncorrectValueAtTheFieldWhenTheResultMakesTheRequestTooLarge() {
		NodeFillResult result = fill(action, node(ALIAS, withHeader(SCRIPT)), ROUND, new FakeRunValues(),
				returning("\"" + "a".repeat(10_485_761) + "\""));

		assertOnlyError(NODE + "/request/header/X-Value", NodeErrorCode.INCORRECT_VALUE, result);
	}

	/** A log line can show a node. The code, the input and the result have the text {@code hidden4711}. */
	@Test
	void theTextOfTheNodeShowsNoCodeNoInputAndNoResultWhenTheNodeHasAScript() {
		PreparedNode prepared = preparedOperation(action,
				node(ALIAS, postWith("\"request\": { \"body\": { \"title\": " + SCRIPT_WITH_THE_VALUE + " } }")));

		NodeFillResult filled = action.fill(prepared, ROUND, aValue("\"hidden4711\""), noElementForm(),
				scriptsIn(returning("\"hidden4711\"")));

		assertInstanceOf(FilledNode.class, filled);
		assertAll(() -> assertFalse(prepared.toString().contains(HIDDEN), "a part of the script in " + prepared),
				() -> assertFalse(filled.toString().contains(HIDDEN), "a value of the script in " + filled));
	}

	/** Fills the node, which gives no error. Each of its scripts returns the result. */
	private PreparedRequest requestOf(String json, String result) {
		return requestOf(node(ALIAS, json), new FakeRunValues(), returning(result));
	}

	private PreparedRequest requestOf(NodeInput node, FakeRunValues values, FakeRunScriptEngine engine) {
		return filledNode(node, values, engine).request();
	}

	private FilledRequestNode filledNode(NodeInput node, FakeRunValues values, FakeRunScriptEngine engine) {
		return assertInstanceOf(FilledRequestNode.class, fill(action, node, List.of(), values, engine));
	}

	/** @param json the value at {@link #VALUE}, as JSON */
	private static FakeRunValues aValue(String json) {
		return new FakeRunValues().withValue(VALUE, valueOf(json));
	}

	/** @return the code of each script that ran, in the order of the runs */
	private static List<String> codesOf(FakeRunScriptEngine engine) {
		return engine.runs().stream().map(Run::code).toList();
	}

	/** @return the values of the inputs of the only script that ran, 1 time */
	private static Object inputsOf(FakeRunScriptEngine engine) {
		assertEquals(1, engine.runs().size(), "the scripts that started");
		return valueOf(engine.runs().getFirst().inputs());
	}

	/** @param position the index of the reference in the text of an expression; {@code null} for another text */
	private static NodeError missing(String path, Integer position) {
		return new NodeError(ALIAS, ROUND, NODE + path, NodeErrorCode.MISSING_VALUE, MissingReason.NO_PLACE, position, "");
	}

	/** @return the errors with an empty message, because only the cause and the repair are free in it */
	private static Set<NodeError> withoutMessages(NodeFillResult result) {
		return errorsOf(result).stream()
			.map(error -> new NodeError(error.alias(), error.round(), error.path(), error.code(), error.reason(),
					error.position(), error.line(), error.error(), "", error.element()))
			.collect(Collectors.toSet());
	}

	private static Arguments withTheCode(NodeErrorCode code, Arguments arguments) {
		return arguments(Stream.concat(Stream.of(code), Stream.of(arguments.get())).toArray());
	}

	/** @return a {@code request} node with the JSON value as the path parameter {@code ticketId} */
	private static String withPath(String value) {
		return "{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"" + TICKETS
				+ "/:ticketId\", \"request\": { \"path\": { \"ticketId\": " + value + " } } }";
	}

	/** @return a {@code request} node with the JSON value as the header {@code X-Value} */
	private static String withHeader(String value) {
		return postWith("\"request\": { \"header\": { \"X-Value\": " + value + " } }");
	}

	/** @param body the body of the node as JSON */
	private static String withContentType(String contentType, String body) {
		return postWith("\"contentType\": " + jsonOf(contentType) + ", \"request\": { \"body\": " + body + " }");
	}

	/** @return an {@code operation} node whose connector accepts the address of its URL */
	private static NodeInput anOperation(String fields) {
		return node(ALIAS, operationOf("POST", "{url}/tickets", fields),
				NodeConnectorFixture.aConnector("https://tickets.example.com:443").build());
	}

}
