package io.opencelium.execution.node;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptOutcome.Limit;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine.Run;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.placesOf;
import static io.opencelium.execution.testsupport.fake.FakeRunScriptEngine.returning;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.fill;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.scriptOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A script as {@code url} gives the full URL of a node.
 * <ul>
 * <li>The URL is only data: the action reads no {@code :name}, no placeholder and no reference in it. It encodes the
 * characters that a URL does not permit, and a number sign. The query parameters of the node come after the ones of the
 * result.</li>
 * <li>An {@code operation} node accepts only an address of its connector, and a {@code request} node with a secret global
 * variable in a header only an address of this variable. Each other address gives {@code new-address} before the send. Other
 * {@code request} nodes accept each address.</li>
 * <li>A result without an address gives {@code no-address}, a username or a password gives {@code incorrect-value}, and
 * {@code null}, a list and an object give {@code wrong-type}. These errors are at the field {@code url}.</li>
 * <li>A script without a value has its error at the script, and an incorrect input has it at the full place in the input.
 * The other fields of the node give their errors too.</li>
 * </ul>
 * The connector accepts only {@value #TICKETS}. A fake script engine gives the outcome of each script, and it reads no
 * JavaScript. No error shows a result: the incorrect ones have the text {@code hidden4711}.
 */
class NodeUrlScriptTest {

	private static final String ALIAS = "updateTicket_1";

	private static final String URL_OF_THE_NODE = "/draft/nodes/updateTicket_1/url";

	private static final String TICKETS = "https://tickets.example.com:443";

	private static final String VALUE = "{#getTicket_1.rs.body.$.value}";

	private static final List<Integer> ROUND = List.of(37);

	/** The code has 2 lines. */
	private static final String CODE = "const path = '/hidden4711';\nreturn base + path;";

	private static final String SCRIPT = scriptOf(CODE, "{}");

	private static final String WITHOUT_VALUES = "\"request\": {}";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("urls")
	void fillGivesTheUrlOfTheResultWhenTheUrlOfARequestNodeIsAScript(String result, String expected) {
		assertEquals(expected, uriOf(WITHOUT_VALUES, returning(jsonOf(result))).toString());
	}

	/** Each argument: the text that the script returns, and the URL of the request. */
	static Stream<Arguments> urls() {
		String tickets = "https://tickets.example.com/tickets";
		return Stream.of(arguments(tickets + "/4711", tickets + "/4711"),
				arguments("http://localhost:8080/tickets", "http://localhost:8080/tickets"),
				arguments(tickets + "/Router 7/a", tickets + "/Router%207/a"),
				arguments(tickets + "/A%2F7", tickets + "/A%2F7"), arguments(tickets + "/7#a", tickets + "/7%23a"),
				arguments(tickets + "?page=2", tickets + "?page=2"),
				arguments(tickets + "/:id/{team}", tickets + "/:id/%7Bteam%7D"),
				arguments(tickets + "/{#global.limit}", tickets + "/%7B%23global.limit%7D"),
				arguments(tickets + "/{##global.limit}", tickets + "/%7B%23%23global.limit%7D"));
	}

	@Test
	void fillAddsTheQueryParametersOfTheNodeWhenTheResultHasAQuery() {
		URI uri = uriOf("\"request\": { \"query\": { \"state\": \"new\" } }",
				returning("\"https://tickets.example.com/tickets?page=2\""));

		assertEquals("https://tickets.example.com/tickets?page=2&state=new", uri.toString());
	}

	/** The action needs the URL for the address and for the request. */
	@Test
	void fillRunsTheScriptOneTimeWithItsInputsWhenTheUrlIsAScript() {
		FakeRunScriptEngine engine = returning("\"https://tickets.example.com/tickets/7\"");
		String script = scriptOf(CODE, """
				{ "base": { "$oc_expr": "{url}" }, "ticket": { "id": "{#getTicket_1.rs.body.$.value}" },
				  "team": "{team}" }""");

		NodeFillResult result = fill(action, operation(script, WITHOUT_VALUES), ROUND,
				new FakeRunValues().withValue("{url}", TICKETS).withValue(VALUE, 7), engine);

		assertInstanceOf(FilledNode.class, result);
		assertEquals(List.of(CODE), engine.runs().stream().map(Run::code).toList());
		assertEquals(Map.of("base", TICKETS, "ticket", Map.of("id", 7), "team", "{team}"),
				valueOf(engine.runs().getFirst().inputs()));
	}

	/** The port 443 is the default of {@code https}, so the first 2 results have the same address. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://tickets.example.com/tickets/7", "https://tickets.example.com:443/tickets/7",
			"https://tickets.example.com?next=https://other.example.com" })
	void fillGivesTheNodeForItsSendWhenTheConnectorAcceptsTheAddressOfTheResult(String result) {
		assertInstanceOf(FilledNode.class,
				fill(action, operation(SCRIPT, WITHOUT_VALUES), ROUND, new FakeRunValues(), returning(jsonOf(result))));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://hidden4711.example.com/tickets", "http://tickets.example.com/hidden4711",
			"https://tickets.example.com:8443/hidden4711", "https://tickets.example.com.hidden4711.example/tickets",
			"https://hidden4711.example.com/?to=https://tickets.example.com:443" })
	void fillGivesNewAddressWhenTheConnectorDoesNotAcceptTheAddressOfTheResult(String result) {
		NodeFillResult filled = fill(action, operation(SCRIPT, WITHOUT_VALUES), ROUND, new FakeRunValues(),
				returning(jsonOf(result)));

		assertOnlyError(URL_OF_THE_NODE, NodeErrorCode.NEW_ADDRESS, filled);
		assertEquals(ROUND, errorsOf(filled).getFirst().round());
	}

	/** The secret has the address {@value #TICKETS}, and the fill asks for no secret. */
	@Test
	void fillGivesNewAddressOnlyForAnotherAddressWhenAHeaderOfTheNodeHasASecretGlobalVariable() {
		NodeInput node = withSecretVariable(
				request(SCRIPT, "\"request\": { \"header\": { \"Authorization\": \"Bearer {#global.token}\" } }"), "token",
				TICKETS);
		FakeRunValues values = new FakeRunValues();

		NodeFillResult anAddressOfTheSecret = fill(action, node, ROUND, values,
				returning("\"https://tickets.example.com/tickets\""));
		NodeFillResult anotherAddress = fill(action, node, ROUND, values,
				returning("\"https://hidden4711.example.com/tickets\""));

		assertInstanceOf(FilledNode.class, anAddressOfTheSecret);
		assertOnlyError(URL_OF_THE_NODE, NodeErrorCode.NEW_ADDRESS, anotherAddress);
		assertEquals(List.of(), values.questions());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"\"", "\"/tickets/hidden4711\"", "\"hidden4711.example.com/tickets\"",
			"\"ftp://hidden4711.example.com/tickets\"", "\"https:///hidden4711\"", "4711", "true" })
	void fillGivesNoAddressWhenTheResultIsAUrlWithoutAnAddress(String result) {
		assertOnlyError(URL_OF_THE_NODE, NodeErrorCode.NO_ADDRESS,
				fill(action, operation(SCRIPT, WITHOUT_VALUES), ROUND, new FakeRunValues(), returning(result)));
		assertOnlyError(URL_OF_THE_NODE, NodeErrorCode.NO_ADDRESS,
				fill(action, request(SCRIPT, WITHOUT_VALUES), ROUND, new FakeRunValues(), returning(result)));
	}

	/** Core cannot find such a credential at a save, because only the run knows the result. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://ada:hidden4711@tickets.example.com/tickets",
			"https://hidden4711@tickets.example.com/tickets" })
	void fillGivesIncorrectValueWhenTheResultHasAUsernameOrAPassword(String result) {
		assertOnlyError(URL_OF_THE_NODE, NodeErrorCode.INCORRECT_VALUE,
				fill(action, operation(SCRIPT, WITHOUT_VALUES), ROUND, new FakeRunValues(), returning(jsonOf(result))));
		assertOnlyError(URL_OF_THE_NODE, NodeErrorCode.INCORRECT_VALUE,
				fill(action, request(SCRIPT, WITHOUT_VALUES), ROUND, new FakeRunValues(), returning(jsonOf(result))));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "[ \"https://tickets.example.com/hidden4711\" ]",
			"{ \"url\": \"https://tickets.example.com/hidden4711\" }" })
	void fillGivesWrongTypeWhenTheResultIsNoSingleValue(String result) {
		assertOnlyError(URL_OF_THE_NODE, NodeErrorCode.WRONG_TYPE,
				fill(action, operation(SCRIPT, WITHOUT_VALUES), ROUND, new FakeRunValues(), returning(result)));
		assertOnlyError(URL_OF_THE_NODE, NodeErrorCode.WRONG_TYPE,
				fill(action, request(SCRIPT, WITHOUT_VALUES), ROUND, new FakeRunValues(), returning(result)));
	}

	/** The error of the header comes too. The URL has no value, but this gives no error of its address. */
	@Test
	void fillGivesTheErrorsOfTheScriptAndOfTheHeaderWhenTheScriptOfTheUrlStopsWithAnError() {
		NodeFillResult result = fill(action,
				request(SCRIPT, "\"request\": { \"header\": { \"X-Value\": \"" + VALUE + "\" } }"), ROUND,
				new FakeRunValues().withMissing(VALUE, MissingReason.NO_PLACE),
				FakeRunScriptEngine.thatRuns(new ScriptOutcome.Failed("ReferenceError", 2)));

		assertEquals(Set.of(URL_OF_THE_NODE + "/$oc_script SCRIPT_FAILED",
				"/draft/nodes/updateTicket_1/request/header/X-Value MISSING_VALUE"), Set.copyOf(placesOf(result)));
		NodeError failed = errorsOf(result).stream()
			.filter(error -> error.code() == NodeErrorCode.SCRIPT_FAILED)
			.findFirst()
			.orElseThrow();
		assertAll(() -> assertEquals(2, errorsOf(result).size(), "the number of the errors"),
				() -> assertEquals(2, failed.line()), () -> assertEquals("ReferenceError", failed.error()),
				() -> assertEquals(ROUND, failed.round()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("outcomesWithoutAValue")
	void fillGivesOnlyTheErrorOfTheScriptWhenTheScriptOfAnOperationNodeGivesNoUrl(NodeErrorCode code,
			ScriptOutcome outcome) {
		NodeFillResult result = fill(action, operation(SCRIPT, WITHOUT_VALUES), ROUND, new FakeRunValues(),
				FakeRunScriptEngine.thatRuns(outcome));

		assertOnlyError(URL_OF_THE_NODE + "/$oc_script", code, result);
	}

	/** Each argument: the code of the error, and the outcome of the script. */
	static Stream<Arguments> outcomesWithoutAValue() {
		return Stream.of(arguments(NodeErrorCode.SCRIPT_FAILED, new ScriptOutcome.Failed("TypeError", 1)),
				arguments(NodeErrorCode.WRONG_RESULT, new ScriptOutcome.WrongResult()),
				arguments(NodeErrorCode.ABOVE_LIMIT, new ScriptOutcome.AboveLimit(Limit.TIME, 5)));
	}

	@Test
	void fillGivesTheErrorAtTheInputAndStartsNoScriptWhenAnInputOfTheScriptOfTheUrlHasNoValue() {
		FakeRunScriptEngine engine = returning("\"https://tickets.example.com/tickets\"");

		NodeFillResult result = fill(action, request(scriptOf(CODE, "{ \"ticket\": { \"id\": \"" + VALUE + "\" } }"),
				WITHOUT_VALUES), ROUND, new FakeRunValues().withMissing(VALUE, MissingReason.NO_PLACE), engine);

		assertOnlyError(URL_OF_THE_NODE + "/$oc_script/inputs/ticket/id", NodeErrorCode.MISSING_VALUE, result);
		assertEquals(List.of(), engine.runs());
	}

	/** Which of the 2 scripts starts first is free. */
	@Test
	void fillStartsOnly1ScriptWhenTheUrlAndTheBodyHaveAScriptAndItIsAboveALimit() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.AboveLimit(Limit.MEMORY, 128));

		NodeFillResult result = fill(action, request(SCRIPT, "\"request\": { \"body\": { \"id\": " + SCRIPT + " } }"),
				ROUND, new FakeRunValues(), engine);

		List<String> places = placesOf(result);
		assertAll(() -> assertEquals(1, engine.runs().size(), "the scripts that started"),
				() -> assertEquals(1, places.size(), "the number of the errors in " + places),
				() -> assertTrue(places.getFirst().endsWith("/$oc_script ABOVE_LIMIT"), "the error " + places));
	}

	/** Fills the {@code request} node, which gives no error, and gives the URL of its request. */
	private URI uriOf(String fields, FakeRunScriptEngine engine) {
		return assertInstanceOf(FilledRequestNode.class,
				fill(action, request(SCRIPT, fields), ROUND, new FakeRunValues(), engine)).request().uri();
	}

	/**
	 * @param url    the URL as JSON
	 * @param fields the other fields of the node, as JSON
	 */
	private static NodeInput request(String url, String fields) {
		return node(ALIAS, "{ \"type\": \"request\", \"method\": \"POST\", \"url\": " + url + ", " + fields + " }");
	}

	/**
	 * @param url    the URL as JSON
	 * @param fields the other fields of the node, as JSON
	 */
	private static NodeInput operation(String url, String fields) {
		return node(ALIAS,
				"{ \"type\": \"operation\", \"connector\": \"tickets\", \"operation\": \"getPrivate\", "
						+ "\"method\": \"POST\", \"url\": " + url + ", " + fields + " }",
				NodeConnectorFixture.aConnector(TICKETS).build());
	}

}
