package io.opencelium.execution.node;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.RunStart;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.placesOf;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.noElementForm;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A header of a {@code request} node can have a secret global variable when the address of the node is an address of this
 * variable. For a fixed URL, the preparation examines the address, so its error has no round. For a URL with a value of
 * the run, the fill examines it. The fill asks for no secret, also when it finds an error in another field.
 * <p>
 * The send asks for the secret directly before the request. So the errors of such a header come from the send, all
 * together and with the round of the node, and the node sends no request. No error shows the secret.
 * <p>
 * No test here sends a request: the nodes of the send have the address {@value #CLOSED}, where no server listens. So a
 * request that goes out by mistake is a failed request, and not an incorrect node.
 */
class NodeSecretHeaderTest {

	private static final String ALIAS = "sendMessage_1";

	private static final String NODE = "/draft/nodes/sendMessage_1";

	private static final String CHAT = "https://chat.example.com:443";

	private static final String CLOSED = "http://127.0.0.1:1";

	private static final String TOKEN = "{#global.token}";

	private static final String VALUE = "{#getTicket_1.rs.body.$.value}";

	private static final List<Integer> ROUND = List.of(37);

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final String secret = HIDDEN + "-" + UUID.randomUUID();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithoutAnAddressOfTheSecret")
	void prepareGivesNewAddressWithoutARoundWhenTheFixedUrlHasNoAddressOfTheSecret(String description, String url,
			String[] addresses) {
		NodeInput node = node(ALIAS, withHeaders(url, "\"Authorization\": \"" + TOKEN + "\""));

		NodePreparationResult result = action.prepare(withSecretVariable(node, "token", addresses));

		assertOnlyError(NODE + "/url", NodeErrorCode.NEW_ADDRESS, result);
		assertEquals(List.of(), errorsOf(result).getFirst().round());
	}

	/** Each argument: a description, the URL of the node, and each address of the secret. */
	static Stream<Arguments> urlsWithoutAnAddressOfTheSecret() {
		String[] chat = { CHAT };
		return Stream.of(arguments("a secret without an address", "https://chat.example.com/messages", new String[0]),
				arguments("another host", "https://hidden4711.example.com/messages", chat),
				arguments("the host as the start of another one", "https://chat.example.com.hidden4711.example/x", chat),
				arguments("the address in the query", "https://hidden4711.example.com/?to=" + CHAT, chat),
				arguments("another port", "https://chat.example.com:8443/messages", chat),
				arguments("another scheme", "http://chat.example.com:443/messages", chat),
				arguments("no address of 2", "http://chat.example.com/messages",
						new String[] { CHAT, "https://other.example.com:443" }));
	}

	/** The rule is for each reference of the node, also for one that the calculation does not read. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"{#global.token}\"", "\"Bearer {#global.token}\"", "\"{#global.token?}\"",
			"{ \"$oc_expr\": \"concat('Bearer ', {#global.token})\" }",
			"{ \"$oc_expr\": \"'none' orElse {#global.token}\" }" })
	void prepareGivesNewAddressWhenEachFormOfAHeaderHasASecretWithAnotherAddress(String header) {
		NodeInput node = node(ALIAS, withHeaders("https://other.example.com/messages", "\"X-Key\": " + header));

		assertOnlyError(NODE + "/url", NodeErrorCode.NEW_ADDRESS, action.prepare(withSecretVariable(node, "token", CHAT)));
	}

	/** A {@code request} node has no connector, so such a message would send the OpenCelium user to an incorrect place. */
	@Test
	void prepareNamesTheUrlTheNodeAndNoConnectorInTheMessageWhenTheAddressIsNew() {
		NodeInput node = node(ALIAS, withHeaders("https://other.example.com/messages", "\"X-Key\": \"" + TOKEN + "\""));

		String message = errorsOf(action.prepare(withSecretVariable(node, "token", CHAT))).getFirst().message();

		assertAll(() -> assertTrue(message.contains("URL"), message),
				() -> assertTrue(message.contains("sendMessage_1"), message),
				() -> assertFalse(message.contains("connector"), message));
	}

	@Test
	void prepareGivesThePreparedNodeWhenTheUrlHasAnAddressOfEachOfThe2SecretsOfTheNode() {
		assertInstanceOf(PreparedNode.class, action.prepare(nodeWith2Secrets("b.example.com")));
	}

	/** Each host has an address of only 1 of the 2 secrets. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "a.example.com", "c.example.com" })
	void prepareGivesNewAddressWhenTheUrlHasAnAddressOfOnly1OfThe2SecretsOfTheNode(String host) {
		assertOnlyError(NODE + "/url", NodeErrorCode.NEW_ADDRESS, action.prepare(nodeWith2Secrets(host)));
	}

	/**
	 * The secret {@code token} has the addresses of the hosts {@code a} and {@code b}, and {@code password} the ones of
	 * {@code b} and {@code c}. The run also has the secret {@code other} with another address, which the node does not name.
	 */
	private static NodeInput nodeWith2Secrets(String host) {
		NodeInput node = node(ALIAS, withHeaders("https://" + host + "/messages", """
				"Authorization": "Bearer {#global.token}", "X-Key": "{#global.password}\""""));
		node = withSecretVariable(node, "token", "https://a.example.com:443", "https://b.example.com:443");
		node = withSecretVariable(node, "password", "https://b.example.com:443", "https://c.example.com:443");
		return withSecretVariable(node, "other", "https://d.example.com:443");
	}

	/** The run must know each reference at its start, also the one to the secret. */
	@Test
	void referencesGivesTheSecretWhenItIsInAHeader() {
		PreparedNode prepared = preparedOperation(action, inTheRun(node(ALIAS, withHeaders(CLOSED, """
				"Authorization": { "$oc_expr": "concat('Bearer ', {#global.token})" }, "X-Key": "T {#global.password}",
				"X-Team": "{#global.team}\""""))));

		assertEquals(Stream.of(TOKEN, "{#global.password}", "{#global.team}").map(RunFixture::read)
			.collect(Collectors.toSet()), Set.copyOf(prepared.references()));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(emptyValue = "", textBlock = """
			hidden4711.example.com,                  NEW_ADDRESS
			chat.example.com:8443,                   NEW_ADDRESS
			hidden4711.example.com/chat.example.com, NEW_ADDRESS
			'',                                      NO_ADDRESS
			ada:hidden4711@chat.example.com,         INCORRECT_VALUE
			""")
	void fillGivesTheErrorOfTheUrlAndAsksForNoSecretWhenAValueGivesTheUrlNoAddressOfTheSecret(String value,
			NodeErrorCode code) {
		FakeRunValues values = withTheSecret().withValue(VALUE, value);
		PreparedNode prepared = preparedOperation(action, withSecretVariable(
				node(ALIAS, withHeaders("https://" + VALUE + "/messages", "\"X-Key\": \"" + TOKEN + "\"")), "token", CHAT));

		NodeFillResult result = action.fill(prepared, ROUND, values, noElementForm(), Optional.empty());

		assertOnlyError(NODE + "/url", code, result);
		assertEquals(ROUND, errorsOf(result).getFirst().round());
		assertNoQuestionForTheSecret(values);
	}

	@Test
	void fillGivesTheFilledNodeAndAsksForNoSecretWhenAValueGivesTheUrlAnAddressOfTheSecret() {
		FakeRunValues values = withTheSecret().withValue(VALUE, "chat.example.com");
		PreparedNode prepared = preparedOperation(action, withSecretVariable(
				node(ALIAS, withHeaders("https://" + VALUE + "/messages", "\"X-Key\": \"" + TOKEN + "\"")), "token", CHAT));

		assertInstanceOf(FilledNode.class, action.fill(prepared, ROUND, values, noElementForm(), Optional.empty()));
		assertNoQuestionForTheSecret(values);
	}

	/** The secret would give an error too, but the send of the node does not come. */
	@Test
	void fillGivesOnlyTheErrorOfTheOtherFieldAndAsksForNoSecretWhenAnotherFieldIsIncorrect() {
		FakeRunValues values = new FakeRunValues().withSecret(TOKEN, secret + "\r\n")
			.withMissing(VALUE, MissingReason.NO_PLACE);
		PreparedNode prepared = preparedOperation(action, inTheRun(node(ALIAS, """
				{ "type": "request", "method": "POST", "url": "http://127.0.0.1:1/messages",
				  "request": { "header": { "X-Key": "{#global.token}" },
				               "body": { "id": "{#getTicket_1.rs.body.$.value}" } } }""")));

		assertOnlyError(NODE + "/request/body/id", NodeErrorCode.MISSING_VALUE,
				action.fill(prepared, ROUND, values, noElementForm(), Optional.empty()));
		assertNoQuestionForTheSecret(values);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectHeadersWithASecret")
	void sendGivesTheErrorOfTheHeaderWithTheRoundAndNoSecretWhenTheFilledHeaderIsIncorrect(String description,
			String header, ValueAnswer answer, NodeError expected) {
		FakeRunValues values = new FakeRunValues().withMissing(VALUE, MissingReason.NOT_EXECUTED);
		Stream.of(TOKEN, "{#global.token.$.id}", "{#global.token.$[*]}")
			.filter(header::contains)
			.forEach(reference -> values.withAnswer(reference, answer));

		NodeResult result = sendFilled("\"Authorization\": " + header, values);

		assertOnlyError(expected.path(), expected.code(), result);
		assertEquals(expected, withoutMessage(errorsOf(result).getFirst()));
	}

	/**
	 * Each argument: a description, the JSON value of the header, the answer of the run for the reference to the secret in
	 * it, and the error. An error of an expression has the path of its text and the position in it, as in each other field.
	 */
	static Stream<Arguments> incorrectHeadersWithASecret() {
		String expression = "{ \"$oc_expr\": \"concat('Bearer ', {#global.token})\" }";
		return Stream.of(
				arguments("a line break in the secret", "\"{#global.token}\"", secretOf("hidden4711\r\nX-Admin: 1"),
						anError(NodeErrorCode.INCORRECT_VALUE, null)),
				arguments("a line break in the secret of a text", "\"Bearer {#global.token}\"",
						secretOf("hidden4711\n"), anError(NodeErrorCode.INCORRECT_VALUE, null)),
				arguments("a control character in the result of an expression", expression, secretOf("hidden4711\0"),
						anError(NodeErrorCode.INCORRECT_VALUE, null)),
				arguments("a character outside ISO-8859-1", "\"{#global.token}\"", secretOf("hidden4711\u20AC"),
						anError(NodeErrorCode.INCORRECT_VALUE, null)),
				arguments("a path with a wildcard, which gives a list", "\"{#global.token.$[*]}\"", secretOf(List.of()),
						anError(NodeErrorCode.WRONG_TYPE, null)),
				arguments("a path without a place in the secret", "\"Bearer {#global.token.$.id}\"",
						new ValueAnswer.Missing(MissingReason.NO_PLACE),
						anError(NodeErrorCode.MISSING_VALUE, MissingReason.NO_PLACE)),
				arguments("a missing value next to the secret", "\"{#getTicket_1.rs.body.$.value} {#global.token}\"",
						secretOf("hidden4711"), anError(NodeErrorCode.MISSING_VALUE, MissingReason.NOT_EXECUTED)),
				arguments("a secret above the size limit", "\"{#global.token}\"",
						new ValueAnswer.AboveLimit(ExceededLimit.RESPONSE_SIZE),
						anError(NodeErrorCode.ABOVE_LIMIT, null)),
				arguments("a function that does not copy the secret",
						"{ \"$oc_expr\": \"concat('Bearer ', lower({#global.token}))\" }", secretOf("hidden4711"),
						anErrorOfTheExpression(NodeErrorCode.SECRET_NOT_PERMITTED, null, 18)),
				arguments("an operator that does not copy the secret", "{ \"$oc_expr\": \"{#global.token} == 'a'\" }",
						secretOf("hidden4711"), anErrorOfTheExpression(NodeErrorCode.SECRET_NOT_PERMITTED, null, 16)),
				arguments("a path of an expression without a place in the secret",
						"{ \"$oc_expr\": \"concat('Bearer ', {#global.token.$.id})\" }",
						new ValueAnswer.Missing(MissingReason.NO_PLACE),
						anErrorOfTheExpression(NodeErrorCode.MISSING_VALUE, MissingReason.NO_PLACE, 18)));
	}

	/** The header between them is correct, so it has no error. */
	@Test
	void sendGivesTheErrorOfEachHeaderWhen2HeadersWithASecretAreIncorrect() {
		FakeRunValues values = new FakeRunValues().withSecret(TOKEN, secret + "\n")
			.withSecret("{#global.password}", secret + "\u20AC");

		NodeResult result = sendFilled("""
				"Authorization": "Bearer {#global.token}", "X-Team": "blue", "X-Key": "{#global.password}\"""", values);

		assertEquals(List.of(NODE + "/request/header/Authorization INCORRECT_VALUE",
				NODE + "/request/header/X-Key INCORRECT_VALUE"), placesOf(result));
		assertAll(() -> assertEquals(List.of(ROUND, ROUND), errorsOf(result).stream().map(NodeError::round).toList()),
				() -> assertFalse(result.toString().contains(HIDDEN), "a part of the secret in " + result));
	}

	/** Each value alone is below the limit of 10,485,760 characters for the parameters and the headers together. */
	@Test
	void sendGivesIncorrectValueAtTheHeaderWhenTheSecretMakesTheRequestTooLarge() {
		String json = """
				{ "type": "request", "method": "GET", "url": "http://127.0.0.1:1/messages",
				  "request": { "query": { "text": "%s" }, "header": { "X-Key": "{#global.token}" } } }"""
			.formatted("x".repeat(10_485_000));
		FilledNode filled = assertInstanceOf(FilledNode.class,
				action.fill(preparedOperation(action, inTheRun(node(ALIAS, json))), ROUND,
						new FakeRunValues().withSecret(TOKEN, HIDDEN + "x".repeat(1_000)), noElementForm(),
						Optional.empty()));

		assertOnlyError(NODE + "/request/header/X-Key", NodeErrorCode.INCORRECT_VALUE,
				NodeFixture.send(action, filled, null, FakeNodeSecrets.none(), new RunStop()));
	}

	/** The header {@code Content-Type} gives the format of the body, and a node cannot send XML. */
	@Test
	void sendGivesUnknownFormatAtTheHeaderWhenTheSecretIsTheMediaTypeOfXml() {
		String json = """
				{ "type": "request", "method": "POST", "url": "http://127.0.0.1:1/messages",
				  "request": { "header": { "Content-Type": "{#global.token}" }, "body": { "id": 7 } } }""";

		NodeResult result = send(node(ALIAS, json), new FakeRunValues().withSecret(TOKEN, "application/xml; key=" + secret));

		assertOnlyError(NODE + "/request/header/Content-Type", NodeErrorCode.UNKNOWN_FORMAT, result);
		assertEquals(ROUND, errorsOf(result).getFirst().round());
	}

	/** The secret itself is correct here, and it does not hide the other cause. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("headersThatNoSecretMakesCorrect")
	void theNodeGivesTheErrorOfTheHeaderAndSendsNothingWhenNoSecretMakesTheHeaderCorrect(String description,
			String headers, String name, NodeErrorCode code) {
		NodeResult result = send(node(ALIAS, withHeaders(CLOSED, headers)), withTheSecret());

		assertOnlyError(NODE + "/request/header/" + name, code, result);
	}

	/** Each argument: a description, the headers as JSON, the name of the incorrect header, and the code. */
	static Stream<Arguments> headersThatNoSecretMakesCorrect() {
		return Stream.of(
				arguments("a name with a space", "\"X Key\": \"{#global.token}\"", "X Key", NodeErrorCode.INCORRECT_VALUE),
				arguments("the name of an earlier header in another case",
						"\"Authorization\": \"none\", \"authorization\": \"{#global.token}\"", "authorization",
						NodeErrorCode.INCORRECT_VALUE),
				arguments("a line break of the node", "\"X-Key\": \"{#global.token}\\r\\nX-Admin: 1\"", "X-Key",
						NodeErrorCode.INCORRECT_VALUE),
				arguments("a list with the secret", "\"X-Key\": [ \"{#global.token}\" ]", "X-Key",
						NodeErrorCode.WRONG_TYPE));
	}

	/** The run cannot decrypt the secret. The text of such a failure can hold the plaintext. */
	@Test
	void sendThrowsTheErrorOfTheExecutionDataWithoutTheSecretWhenTheRunCannotReadTheSecret() {
		PreparedNode prepared = preparedOperation(action,
				inTheRun(node(ALIAS, withHeaders(CLOSED, "\"Authorization\": \"Bearer {#global.token}\""))));
		RunStart start = new RunStart(RunFixture.DEFAULT_LIMITS, List.of(new Step(ALIAS)),
				Map.of(ALIAS, prepared.references()), Map.of(), Optional.empty(), Map.of(), Map.of("token", () -> {
					throw new IllegalArgumentException(secret);
				}), Map.of());
		try (ExecutionData data = new ExecutionData(EVALUATION_THREADS, start)) {
			FilledNode filled = assertInstanceOf(FilledNode.class,
					action.fill(prepared, List.of(), data.viewOf(ALIAS, List.of()), noElementForm(), Optional.empty()));

			IllegalStateException failure = assertThrowsExactly(IllegalStateException.class,
					() -> NodeFixture.send(action, filled, null, FakeNodeSecrets.none(), new RunStop()));

			String text = withItsCauses(failure);
			assertAll(() -> assertTrue(text.contains(IllegalArgumentException.class.getName()), "the class of the failure"),
					() -> assertFalse(text.contains(secret), "the secret in the exception"));
		}
	}

	/**
	 * The preparation does not know that {@code other} is secret, so it did not compare the address of the URL with the ones
	 * of {@code other}. This is an error of the engine, and the value must not go out with the known secret.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"{#global.token} {#global.other}\"",
			"{ \"$oc_expr\": \"concat({#global.token}, {#global.other})\" }" })
	void sendThrowsIllegalStateExceptionWithoutTheSecretWhenTheHeaderHasASecretThatThePreparationDoesNotKnow(
			String header) {
		FakeRunValues values = withTheSecret().withSecret("{#global.other}", secret);

		IllegalStateException failure = assertThrowsExactly(IllegalStateException.class,
				() -> sendFilled("\"Authorization\": " + header, values));

		assertFalse(withItsCauses(failure).contains(secret), "the secret in the exception");
	}

	/** Fills the node with these headers, which gives no error, and sends it in the round 37. */
	private NodeResult sendFilled(String headers, FakeRunValues values) {
		FilledNode filled = assertInstanceOf(FilledNode.class,
				action.fill(preparedOperation(action, inTheRun(node(ALIAS, withHeaders(CLOSED, headers)))), ROUND,
						values, noElementForm(), Optional.empty()));
		return NodeFixture.send(action, filled, null, FakeNodeSecrets.none(), new RunStop());
	}

	/** Prepares, fills and sends the node in the round 37, until an operation gives errors. */
	private NodeResult send(NodeInput node, FakeRunValues values) {
		return switch (action.prepare(inTheRun(node))) {
			case PreparedNode prepared ->
				NodeFixture.send(action, prepared, ROUND, values, null, FakeNodeSecrets.none());
			case IncorrectNode incorrect -> incorrect;
		};
	}

	/** @return the node in a run whose secrets {@code token} and {@code password} have the address {@value #CLOSED} */
	private static NodeInput inTheRun(NodeInput node) {
		return withSecretVariable(withSecretVariable(node, "token", CLOSED), "password", CLOSED);
	}

	private FakeRunValues withTheSecret() {
		return new FakeRunValues().withSecret(TOKEN, secret);
	}

	private static void assertNoQuestionForTheSecret(FakeRunValues values) {
		assertFalse(values.questions().contains(TOKEN), "a question for the secret");
	}

	private static ValueAnswer secretOf(Object value) {
		return new ValueAnswer.Value(value, true);
	}

	/** @return the error of the header {@code Authorization} in the round 37, with an empty message */
	private static NodeError anError(NodeErrorCode code, MissingReason reason) {
		return new NodeError(ALIAS, ROUND, NODE + "/request/header/Authorization", code, reason, null, "");
	}

	/** @param position the index of the reference, of the operator or of the function in the text of the expression */
	private static NodeError anErrorOfTheExpression(NodeErrorCode code, MissingReason reason, int position) {
		return new NodeError(ALIAS, ROUND, NODE + "/request/header/Authorization/$oc_expr", code, reason, position, "");
	}

	/** @return the error with an empty message, because only the cause and the repair are free in it */
	private static NodeError withoutMessage(NodeError error) {
		return new NodeError(error.alias(), error.round(), error.path(), error.code(), error.reason(), error.position(),
				"");
	}

	/** @param headers the names and the values of the headers as JSON */
	private static String withHeaders(String url, String headers) {
		return "{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"" + url + "\", \"request\": { \"header\": { "
				+ headers + " } } }";
	}

	/** The class and the message of the exception and of each of its causes, as a log shows them. */
	private static String withItsCauses(Throwable failure) {
		StringWriter text = new StringWriter();
		failure.printStackTrace(new PrintWriter(text, true));
		return text.toString();
	}

}
