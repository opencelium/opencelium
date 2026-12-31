package io.opencelium.execution.node;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.placesOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.getOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withOrder;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSplit;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.inPartsOf;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A secret global variable is permitted only in a header of a {@code request} node. At each other place of this node, and
 * at each place of an {@code operation} node, the preparation gives the error {@code secret-place}. So the error comes
 * before the first request of the run, and it has no round. It comes also for a reference that a calculation does not read,
 * and for a media type or a path parameter that does not go out.
 * <p>
 * The 1 exception is a header that the HTTP client writes itself, for example {@code Host}. It has no effect, so a secret
 * there gives no error in the 2 node types, and the run does not get the reference.
 * <p>
 * The error has the path of the field, as each other error of the node: a list of parameters is 1 field, and the path of
 * an expression ends with the key of its text. An error in an expression has the position of the first reference to a
 * secret in this text, and each other error has no position.
 * <p>
 * In each test, the run has the secret global variable {@code token} with the address {@value #TICKETS}. Each node with an
 * error has this address too, so only the place is incorrect.
 */
class NodeSecretPlaceTest {

	private static final String ALIAS = "createTicket_1";

	private static final String NODE = "/draft/nodes/createTicket_1";

	private static final String TICKETS = "https://tickets.example.com:443";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("placesOfARequestNode")
	void prepareGivesSecretPlaceWithoutARoundWhenTheSecretIsOutsideTheHeadersOfARequestNode(String place, String path,
			Integer position, String json) {
		assertSecretPlace(path, position, node(ALIAS, json));
	}

	/**
	 * Each argument: the place, the path of its field in the node, the position in the text of the expression, and the
	 * node. The position is {@code null} outside an expression.
	 */
	static Stream<Arguments> placesOfARequestNode() {
		return Stream.concat(placesInTheUrlAndTheParameters(), placesInTheBody());
	}

	private static Stream<Arguments> placesInTheUrlAndTheParameters() {
		return Stream.of(
				arguments("the path of the URL", "/url", null,
						getOf("https://tickets.example.com/hidden4711/{#global.token}")),
				arguments("the host of the URL", "/url", null, getOf("https://{#global.token}/tickets")),
				arguments("the full URL", "/url", null, getOf("{#global.token}")),
				arguments("contentType", "/contentType", null, postWith("""
						"contentType": "{#global.token}", "request": { "body": { "subject": "Router" } }""")),
				arguments("contentType of a node without a body", "/contentType", null, postWith("""
						"contentType": "text/{#global.token}\"""")),
				arguments("a path parameter", "/request/path/ticketId", null, withPath("\"hidden4711 {#global.token}\"")),
				arguments("an expression of a path parameter", "/request/path/ticketId/$oc_expr", 21,
						withPath("{ \"$oc_expr\": \"concat('hidden4711', {#global.token})\" }")),
				arguments("a path parameter that only the fragment of the URL has", "/request/path/part", null, """
						{ "type": "request", "method": "GET", "url": "https://tickets.example.com/tickets#:part",
						  "request": { "path": { "part": "{#global.token}" } } }"""),
				arguments("a query parameter", "/request/query/key", null, withQuery("\"{#global.token}\"")),
				arguments("a query parameter that permits a missing value", "/request/query/key", null,
						withQuery("\"{#global.token?}\"")),
				arguments("a query parameter with a path into the secret", "/request/query/key", null,
						withQuery("\"{#global.token.$.id}\"")),
				arguments("2 elements of the list of a query parameter", "/request/query/key", null,
						withQuery("[ \"hidden4711\", \"{#global.token}\", \"Bearer {#global.token}\" ]")),
				arguments("an expression of a query parameter", "/request/query/key/$oc_expr", 0,
						withQuery("{ \"$oc_expr\": \"{#global.token}\" }")),
				arguments("an expression with another reference before 2 references to the secret",
						"/request/query/key/$oc_expr", 23,
						withQuery("{ \"$oc_expr\": \"concat({#global.team}, {#global.token}, {#global.token})\" }")),
				arguments("an expression with the text of the reference before the secret", "/request/query/key/$oc_expr",
						26, withQuery("{ \"$oc_expr\": \"concat('{#global.token}', {#global.token})\" }")),
				arguments("an expression in the list of a query parameter", "/request/query/key/1/$oc_expr", 7,
						withQuery("[ \"hidden4711\", { \"$oc_expr\": \"base64({#global.token})\" } ]")));
	}

	private static Stream<Arguments> placesInTheBody() {
		return Stream.of(
				arguments("the full JSON body", "/request/body", null, withBody("application/json", "\"{#global.token}\"")),
				arguments("a value in the JSON body", "/request/body/ticket/tags/1", null,
						withBody("application/json", """
								{ "ticket": { "tags": [ "hidden4711", "CI {#global.token}" ] } }""")),
				arguments("the expression of the full JSON body", "/request/body/$oc_expr", 21,
						withBody("application/json", "{ \"$oc_expr\": \"concat('hidden4711', {#global.token})\" }")),
				arguments("an expression in the JSON body that does not read the secret",
						"/request/body/notes/0/$oc_expr", 20,
						withBody("application/json", """
								{ "notes": [ { "$oc_expr": "'hidden4711' orElse {#global.token}" } ] }""")),
				arguments("a field of a form", "/request/body/key", null,
						withBody("application/x-www-form-urlencoded", "{ \"key\": \"{#global.token}\" }")),
				arguments("the list of a field of a form", "/request/body/key", null,
						withBody("application/x-www-form-urlencoded",
								"{ \"key\": [ \"hidden4711\", \"{#global.token}\" ] }")),
				arguments("the expression of a full form", "/request/body/$oc_expr", 0,
						withBody("application/x-www-form-urlencoded", "{ \"$oc_expr\": \"{#global.token}\" }")),
				arguments("a text body", "/request/body", null, withBody("text/plain", "\"hidden4711 {#global.token}\"")),
				arguments("a body whose format only the run gives", "/request/body/key", null,
						withBody("{#getTicket_1.rs.header.$.Content-Type}", "{ \"key\": \"{#global.token}\" }")));
	}

	/** The preparation must look into the description of 1 element as into another array, or a node could send a secret. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{ "id": "ID", "key": "{#global.token}" }                                         | /key          |
			"hidden4711 ID {#global.token}"                                                  | ``            |
			{ "id": "ID", "notes": [ 7, "{#global.token}" ] }                                | /notes/1      |
			{ "id": "ID", "key": { "$oc_expr": "concat('hidden4711', {#global.token})" } }   | /key/$oc_expr | 21
			{ "$oc_expr": "concat('hidden4711', {#global.token}, ID)" }                      | /$oc_expr     | 21
			""")
	void prepareGivesSecretPlaceWhenTheSecretIsInTheElementFormOfADividedList(String entry, String path,
			Integer position) {
		String body = "{ \"tickets\": [ " + entry.replace("ID", "{#getTickets_1.rs.body.$.result[*].id}") + " ] }";

		assertSecretPlace("/request/body/tickets/0" + path, position,
				withTheElementForm(node(ALIAS, withBody("application/json", body))));
		assertSecretPlace("/request/body/tickets/0" + path, position,
				withTheElementForm(anOperationNode("{url}/tickets", "\"request\": { \"body\": " + body + " }")));
	}

	private static NodeInput withTheElementForm(NodeInput node) {
		return withOrder(withSplit(node, inPartsOf(100)), List.of(new Step("getTickets_1"), new Step(ALIAS)));
	}

	/** The connector accepts the address of the secret too. A placeholder of an item is next to the secret in 3 places. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("placesOfAnOperationNode")
	void prepareGivesSecretPlaceWithoutARoundWhenTheSecretIsInAnOperationNode(String place, String path,
			Integer position, String url, String fields) {
		assertSecretPlace(path, position, anOperationNode(url, fields));
	}

	/**
	 * Each argument: the place, the path of its field in the node, the position in the text of the expression, the URL, and
	 * the other fields of the node. The position is {@code null} outside an expression.
	 */
	static Stream<Arguments> placesOfAnOperationNode() {
		return Stream.of(
				arguments("a header", "/request/header/X-Key", null, "{url}/tickets", """
						"request": { "header": { "X-Key": "{#global.token}" } }"""),
				arguments("a header with other characters", "/request/header/Authorization", null, "{url}/tickets", """
						"request": { "header": { "Authorization": "{team} {#global.token}" } }"""),
				arguments("an expression of a header", "/request/header/X-Key/$oc_expr", 18, "{url}/tickets", """
						"request": { "header": { "X-Key": { "$oc_expr": "concat('Bearer ', {#global.token})" } } }"""),
				arguments("the header Content-Type", "/request/header/Content-Type", null, "{url}/tickets", """
						"request": { "header": { "Content-Type": "{#global.token}" }, "body": 7 }"""),
				arguments("the URL", "/url", null, "{url}/{#global.token}", "\"request\": {}"),
				arguments("contentType", "/contentType", null, "{url}/tickets", """
						"contentType": "text/{#global.token}", "request": { "body": 7 }"""),
				arguments("a path parameter", "/request/path/id", null, "{url}/:id", """
						"request": { "path": { "id": "{team} {#global.token}" } }"""),
				arguments("an expression with a placeholder and another reference before the secret",
						"/request/query/key/$oc_expr", 31, "{url}/tickets", """
								"request": { "query": { "key": {
								  "$oc_expr": "concat({team}, {#global.team}, {#global.token})" } } }"""),
				arguments("a value in the body", "/request/body/notes/0", null, "{url}/tickets", """
						"request": { "body": { "notes": [ "CI {#global.token}" ] } }"""));
	}

	/** The 2 expressions have different paths, but the list is 1 field, so only its first incorrect element counts. */
	@Test
	void prepareGives1ErrorWhen2ExpressionsInTheListOfAQueryParameterHaveTheSecret() {
		assertSecretPlace("/request/query/key/0/$oc_expr", 0, node(ALIAS, withQuery("""
				[ { "$oc_expr": "{#global.token}" }, { "$oc_expr": "base64({#global.token})" } ]""")));
	}

	/** The secret in the header is correct, so it has no error. */
	@Test
	void prepareGivesSecretPlaceTogetherWithTheOtherErrorsWithoutARoundWhenMoreFieldsAreIncorrect() {
		NodePreparationResult result = action.prepare(inTheRun(node(ALIAS, """
				{ "type": "request", "method": "TRACE", "url": "https://tickets.example.com/tickets/:ticketId",
				  "contentType": "application/xml",
				  "request": { "path": { "ticketId": "" }, "query": { "key": "{#global.token}", "state": "new" },
				               "header": { "Authorization": "Bearer {#global.token}" },
				               "body": { "key": "{#global.token}", "note": "CI {#global.token}", "id": 7 } } }""")));

		assertEquals(List.of(NODE + "/method INCORRECT_VALUE", NODE + "/contentType UNKNOWN_FORMAT",
				NODE + "/request/path/ticketId INCORRECT_VALUE", NODE + "/request/query/key SECRET_PLACE",
				NODE + "/request/body/key SECRET_PLACE", NODE + "/request/body/note SECRET_PLACE"), placesOf(result));
		errorsOf(result).forEach(error -> assertEquals(List.of(), error.round(), error.path()));
	}

	/** The run gives a node only the values of its references, so nobody asks for the secret of such a header. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("nodesWithTheSecretInAHeaderWithoutAnEffect")
	void prepareGivesThePreparedNodeWithoutTheReferenceWhenTheHttpClientWritesTheHeaderWithTheSecret(String description,
			NodeInput node) {
		PreparedNode prepared = assertInstanceOf(PreparedNode.class, action.prepare(inTheRun(node)));

		assertEquals(Set.of(RunFixture.read("{#global.team}")), Set.copyOf(prepared.references()));
	}

	/** Each argument: a description, and the node. The host {@code other} is no address of the secret. */
	static Stream<Arguments> nodesWithTheSecretInAHeaderWithoutAnEffect() {
		String request = """
				"request": { "header": { "Host": "{#global.token}", "connection": "Bearer {#global.token}",
				                         "Upgrade": { "$oc_expr": "concat('a', {#global.token})" },
				                         "X-Team": "{#global.team}" } }""";
		return Stream.of(
				arguments("a request node with another address than the secret", node(ALIAS, """
						{ "type": "request", "method": "GET", "url": "https://other.example.com/tickets", %s }"""
					.formatted(request))),
				arguments("an operation node", anOperationNode("{url}/tickets", request)));
	}

	/** The name of a global variable is case-sensitive, so {@code Token} is not secret. */
	@Test
	void prepareGivesThePreparedNodeWhenTheSecretIsInAHeaderAndTheOtherPlacesHaveAnotherGlobalVariable() {
		NodePreparationResult result = action.prepare(inTheRun(node(ALIAS, """
				{ "type": "request", "method": "POST", "url": "https://tickets.example.com/{#global.Token}/:ticketId",
				  "contentType": "{#global.type}",
				  "request": { "path": { "ticketId": "{#global.Token}" }, "query": { "key": "{#global.Token}" },
				               "header": { "Authorization": "Bearer {#global.token}", "X-Team": "{#global.Token}" },
				               "body": { "key": "{#global.Token}", "note": { "$oc_expr": "'{#global.token}'" } } } }""")));

		assertInstanceOf(PreparedNode.class, result);
	}

	/** Asserts that the preparation gives only the error of the place, and that its message shows no text of the node. */
	private void assertSecretPlace(String path, Integer position, NodeInput node) {
		NodePreparationResult result = action.prepare(inTheRun(node));

		assertOnlyError(NODE + path, NodeErrorCode.SECRET_PLACE, result);
		NodeError error = errorsOf(result).getFirst();
		assertAll(() -> assertEquals(ALIAS, error.alias()), () -> assertEquals(List.of(), error.round(), "the round"),
				() -> assertNull(error.reason(), "the reason of a missing value"),
				() -> assertEquals(position, error.position(), "the position in the expression"));
	}

	/** @return the {@code operation} node, whose connector accepts only {@value #TICKETS} */
	private static NodeInput anOperationNode(String url, String fields) {
		return node(ALIAS, operationOf("POST", url, fields), NodeConnectorFixture.aConnector(TICKETS).build());
	}

	private static NodeInput inTheRun(NodeInput node) {
		return withSecretVariable(node, "token", TICKETS);
	}

	/** @param value the value of the path parameter {@code ticketId} as JSON */
	private static String withPath(String value) {
		return """
				{ "type": "request", "method": "GET", "url": "https://tickets.example.com/tickets/:ticketId",
				  "request": { "path": { "ticketId": %s } } }""".formatted(value);
	}

	/** @param value the value of the query parameter {@code key} as JSON */
	private static String withQuery(String value) {
		return postWith("\"request\": { \"query\": { \"key\": " + value + " } }");
	}

	/** @param body the body of the node as JSON */
	private static String withBody(String contentType, String body) {
		return postWith("\"contentType\": \"" + contentType + "\", \"request\": { \"body\": " + body + " }");
	}

}
