package io.opencelium.core.workflow.rules;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rules of the fields of a workflow and of its nodes, and the limits of its draft. The examination names each
 * unknown, missing and incorrect field with the alias of its node, its JSON Pointer in the body and its code, and an
 * incorrect part hides no error of another part. It gives 100 errors or less.
 * <p>
 * Each test gives the fields of 1 or more nodes to a workflow that is correct in each other part, so that the workflow
 * has exactly the errors of those fields. {@link ScriptPlaceRulesTest} has the rules of a script in a field of a node.
 */
class NodeRulesTest {

	private static final String ALIAS = "node_1";

	private static final String NODE = "/draft/nodes/" + ALIAS;

	/** A text of 34 digits, the largest number of digits. */
	private static final String DIGITS_34 = "1234567890123456789012345678901234";

	/**
	 * The JSON escape of the first half of a surrogate pair. UTF-8 has no form for the character itself, so a test puts
	 * the escape into the JSON text of a workflow, and never into its JSON tree.
	 */
	private static final String HALF_OF_A_PAIR = "\\ud83d";

	/** The JSON text of a script in a field of a node. */
	private static final String SCRIPT = "{ \"$oc_script\": { \"code\": \"return 5;\" } }";

	@Test
	void examineGivesNoErrorWhenTheWorkflowHasEachNodeType() {
		assertThat(errorsOf(WorkflowFixture.withEachNodeType())).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("nodesWithTheirNecessaryFields")
	void examineGivesNoErrorWhenANodeHasOnlyItsNecessaryFields(String type, String node) {
		assertThat(errorsOfNode(node)).isEmpty();
	}

	static Stream<Arguments> nodesWithTheirNecessaryFields() {
		return Stream.of(arguments("operation", operation("")), arguments("request", request("")),
				arguments("if", condition("")), arguments("loop", loop("")),
				arguments("parallel", "{ \"type\": \"parallel\" }"),
				arguments("operation with a script as the URL",
						"{ \"type\": \"operation\", \"connector\": \"6f1c2a\", \"method\": \"GET\", \"url\": " + SCRIPT + " }"),
				arguments("request with a script as the URL",
						"{ \"type\": \"request\", \"method\": \"GET\", \"url\": " + SCRIPT + " }"),
				arguments("if with a script", "{ \"type\": \"if\", \"condition\": " + SCRIPT + " }"),
				arguments("loop with a script", "{ \"type\": \"loop\", \"items\": " + SCRIPT + " }"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("nodesWithEachField")
	void examineGivesNoErrorWhenANodeHasEachFieldOfItsType(String type, String node) {
		assertThat(errorsOfNode(node)).isEmpty();
	}

	static Stream<Arguments> nodesWithEachField() {
		String fieldsOfARequest = """
				, "name": "Send", "protocol": "http", "contentType": "application/json",
				  "request": { "query": { "state": "new" }, "header": { "X-Trace": "a" }, "body": { "a": [1, true, null] } }
				""";
		return Stream.of(arguments("operation", operation(fieldsOfARequest + ", \"operation\": \"getTickets\"")),
				arguments("request", request(fieldsOfARequest)), arguments("if", condition(", \"name\": \"Open?\"")),
				arguments("loop", loop(", \"name\": \"Each ticket\", \"concurrency\": 10")),
				arguments("parallel", "{ \"type\": \"parallel\", \"name\": \"Both\" }"));
	}

	@ParameterizedTest(name = "{0} without {1}")
	@CsvSource(delimiter = '|', textBlock = """
			operation | connector | { "type": "operation", "method": "GET", "url": "https://api.example.com" }
			operation | method    | { "type": "operation", "connector": "6f1c2a", "url": "https://api.example.com" }
			operation | url       | { "type": "operation", "connector": "6f1c2a", "method": "GET" }
			request   | method    | { "type": "request", "url": "https://api.example.com" }
			request   | url       | { "type": "request", "method": "GET" }
			if        | condition | { "type": "if" }
			loop      | items     | { "type": "loop", "concurrency": 10 }
			no type   | type      | { "name": "Get tickets" }
			""")
	void examineGivesMissingFieldWhenANodeHasNoNecessaryField(String type, String field, String node) {
		assertThat(errorsOfNode(node)).containsExactly(new Found(ALIAS, NODE + "/" + field, "missing-field"));
	}

	@ParameterizedTest(name = "{1} in {0}")
	@MethodSource("nodesWithAnUnknownField")
	void examineGivesUnknownFieldWhenANodeHasAFieldThatItsTypeDoesNotHave(String type, String field, String node) {
		assertThat(errorsOfNode(node)).containsExactly(new Found(ALIAS, NODE + "/" + field, "unknown-field"));
	}

	static Stream<Arguments> nodesWithAnUnknownField() {
		return Stream.of(arguments("operation", "colour", operation(", \"colour\": \"red\"")),
				arguments("operation", "condition", operation(", \"condition\": \"true\"")),
				arguments("request", "connector", request(", \"connector\": \"6f1c2a\"")),
				arguments("request", "operation", request(", \"operation\": \"getTickets\"")),
				arguments("request", "request/headers", request(", \"request\": { \"headers\": {} }")),
				arguments("if", "url", condition(", \"url\": \"https://api.example.com\"")),
				arguments("if", "then", condition(", \"then\": []")),
				arguments("loop", "condition", loop(", \"condition\": \"true\"")),
				arguments("parallel", "branches", "{ \"type\": \"parallel\", \"branches\": [] }"),
				arguments("parallel", "concurrency", "{ \"type\": \"parallel\", \"concurrency\": 2 }"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("nodesWithAValueOfAnotherJsonType")
	void examineGivesWrongTypeWhenAFieldHasAnotherJsonType(String form, String field, String node) {
		assertThat(errorsOfNode(node)).containsExactly(new Found(ALIAS, NODE + "/" + field, "wrong-type"));
	}

	static Stream<Arguments> nodesWithAValueOfAnotherJsonType() {
		return Stream.of(arguments("a number as the name", "name", request(", \"name\": 5")),
				arguments("a number as the operation", "operation", operation(", \"operation\": 5")),
				arguments("a list as the content type", "contentType", request(", \"contentType\": []")),
				arguments("a text as the request", "request", request(", \"request\": \"a\"")),
				arguments("a text as the path of the request", "request/path",
						request(", \"request\": { \"path\": \"a\" }")),
				arguments("a list as the query of the request", "request/query",
						request(", \"request\": { \"query\": [\"a\"] }")),
				arguments("a text as the header of the request", "request/header",
						request(", \"request\": { \"header\": \"a\" }")),
				arguments("a text as the concurrency", "concurrency", loop(", \"concurrency\": \"10\"")),
				arguments("a number as the connector", "connector",
						"{ \"type\": \"operation\", \"connector\": 5, \"method\": \"GET\", \"url\": \"https://a.example\" }"),
				arguments("a boolean as the method", "method",
						"{ \"type\": \"request\", \"method\": true, \"url\": \"https://a.example\" }"),
				arguments("a number as the URL", "url", "{ \"type\": \"request\", \"method\": \"GET\", \"url\": 5 }"),
				arguments("a boolean as the condition", "condition", "{ \"type\": \"if\", \"condition\": true }"),
				arguments("a list as the items", "items", "{ \"type\": \"loop\", \"items\": [\"a\"] }"));
	}

	/** The media type can hold a reference to the result of a script node, but it is a text and never a script. */
	@Test
	void examineGivesWrongTypeOnlyAtTheContentTypeWhenTheBodyAndTheContentTypeAreAScript() {
		assertThat(errorsOfNode(
				request(", \"contentType\": " + SCRIPT + ", \"request\": { \"body\": " + SCRIPT + " }")))
			.containsExactly(new Found(ALIAS, NODE + "/contentType", "wrong-type"));
	}

	/** A null is a value of another JSON type, also for a field that a node can omit. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			type           | { "type": null }
			name           | { "type": "parallel", "name": null }
			connector      | { "type": "operation", "connector": null, "method": "GET", "url": "{url}/tickets" }
			operation      | { "type": "operation", "connector": "6f1c2a", "operation": null, "method": "GET", "url": "{url}" }
			method         | { "type": "request", "method": null, "url": "https://api.example.com" }
			url            | { "type": "request", "method": "GET", "url": null }
			protocol       | { "type": "request", "method": "GET", "url": "https://api.example.com", "protocol": null }
			contentType    | { "type": "request", "method": "GET", "url": "https://api.example.com", "contentType": null }
			request        | { "type": "request", "method": "GET", "url": "https://api.example.com", "request": null }
			request/path   | { "type": "request", "method": "GET", "url": "https://a.example", "request": { "path": null } }
			request/query  | { "type": "request", "method": "GET", "url": "https://a.example", "request": { "query": null } }
			request/header | { "type": "request", "method": "GET", "url": "https://a.example", "request": { "header": null } }
			condition      | { "type": "if", "condition": null }
			items          | { "type": "loop", "items": null }
			concurrency    | { "type": "loop", "items": "{#webhook.body.$.tickets[*]}", "concurrency": null }
			""")
	void examineGivesWrongTypeWhenAFieldOfANodeIsNull(String field, String node) {
		assertThat(errorsOfNode(node)).containsExactly(new Found(ALIAS, NODE + "/" + field, "wrong-type"));
	}

	/** The operation ID only names the operation of the invoker that the node comes from, so core examines no part of it. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "getTickets", "no such operation!" })
	void examineGivesNoErrorWhenTheOperationIdIsAnyText(String operationId) {
		assertThat(errorsOfNode(operation(", \"operation\": \"" + operationId + "\""))).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"text\": \"a\" }", "[ \"a\", 1 ]", "\"a\"", "1.50", "true", "null",
			"{ \"\\ud83d\\ude00\": \"\\ud83d\\ude00\" }" })
	void examineGivesNoErrorWhenTheBodyOfARequestIsAnyJsonValue(String body) {
		assertThat(errorsOfNode(requestWithBody(body))).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"text\"", "5", "[]", "true", "null" })
	void examineGivesWrongTypeAndTheErrorOfTheOtherNodeWhenANodeIsNoJsonObject(String node) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put(ALIAS, node);
		nodes.put("if_1", condition(", \"colour\": \"red\""));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactlyInAnyOrder(
				new Found(ALIAS, NODE, "wrong-type"), new Found("if_1", "/draft/nodes/if_1/colour", "unknown-field"));
	}

	/** The type gives the other fields of a node, so a node with an unknown type has only the error of its type. */
	@Test
	void examineGivesOnlyInvalidValueAtTheTypeWhenCoreHasNoSuchNodeType() {
		assertThat(errorsOfNode("{ \"type\": \"jump\", \"target\": \"if_1\" }"))
			.containsExactly(new Found(ALIAS, NODE + "/type", "invalid-value"));
	}

	@Test
	void examineGivesInvalidValueWhenTheProtocolIsNotHttp() {
		assertThat(errorsOfNode(request(", \"protocol\": \"ftp\"")))
			.containsExactly(new Found(ALIAS, NODE + "/protocol", "invalid-value"));
	}

	@ParameterizedTest(name = "{0} {1}")
	@CsvSource(delimiter = '|', textBlock = """
			request   | http://api.example.com/tickets
			request   | https://api.example.com/tickets
			request   | {#webhook.body.$.baseUrl}/tickets
			operation | http://api.example.com/tickets
			operation | https://api.example.com/tickets
			operation | {#webhook.body.$.baseUrl}/tickets
			operation | {url}/tickets
			""")
	void examineGivesNoErrorWhenTheUrlHasACorrectStart(String type, String url) {
		assertThat(errorsOfNode(nodeWithUrl(type, url))).isEmpty();
	}

	/** Only an operation node has a connector, so only its URL can start with a placeholder. */
	@ParameterizedTest(name = "{0} {1}")
	@CsvSource(delimiter = '|', textBlock = """
			request   | ftp://api.example.com/tickets
			request   | file:///etc/hosts
			request   | httpx://api.example.com/tickets
			request   | /tickets
			request   | api.example.com/tickets
			request   | {url}/tickets
			operation | ftp://api.example.com/tickets
			operation | /tickets
			""")
	void examineGivesInvalidValueWhenTheUrlHasAnotherStart(String type, String url) {
		assertThat(errorsOfNode(nodeWithUrl(type, url)))
			.containsExactly(new Found(ALIAS, NODE + "/url", "invalid-value"));
	}

	/** A character is a Unicode code point: each face is 1 character and 2 values of the type {@code char}. */
	@Test
	void examineGivesNoErrorWhenTheNameOfANodeHas100Characters() {
		assertThat(errorsOfNode(request(", \"name\": \"" + "a".repeat(100) + "\""))).isEmpty();
		assertThat(errorsOfNode(request(", \"name\": \"" + "\uD83D\uDE00".repeat(100) + "\""))).isEmpty();
	}

	@Test
	void examineGivesOutsideLimitsWhenTheNameOfANodeHas101Characters() {
		assertThat(errorsOfNode(request(", \"name\": \"" + "a".repeat(101) + "\"")))
			.containsExactly(new Found(ALIAS, NODE + "/name", "outside-limits"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 1, 50 })
	void examineGivesNoErrorWhenTheConcurrencyIs1To50(int concurrency) {
		assertThat(errorsOfNode(loop(", \"concurrency\": " + concurrency))).isEmpty();
	}

	/** The last value is 1 when a reader keeps only its lower 32 bits. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(longs = { 0, 51, -1, 4_294_967_297L })
	void examineGivesOutsideLimitsWhenTheConcurrencyIsNot1To50(long concurrency) {
		assertThat(errorsOfNode(loop(", \"concurrency\": " + concurrency)))
			.containsExactly(new Found(ALIAS, NODE + "/concurrency", "outside-limits"));
	}

	@Test
	void examineGivesOneErrorAtTheConcurrencyWhenItIsNoWholeNumber() {
		assertThat(errorsOfNode(loop(", \"concurrency\": 1.5"))).singleElement()
			.returns(ALIAS, Found::alias)
			.returns(NODE + "/concurrency", Found::path);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("correctAliases")
	void examineGivesNoErrorWhenTheAliasIsAnId(String alias) {
		assertThat(errorsOf(WorkflowFixture.withNode(alias, request("")))).isEmpty();
	}

	static Stream<String> correctAliases() {
		return Stream.of("a", "Z", "get-Tickets_1", "global_1", "run_1", "a".repeat(100));
	}

	/** The path is a JSON Pointer, so {@code ~} is {@code ~0} and {@code /} is {@code ~1} in it. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectAliases")
	void examineGivesInvalidAliasWhenTheAliasIsNoIdOrIsReserved(String alias, String keyInThePath) {
		assertThat(errorsOf(WorkflowFixture.withNode(alias, request(""))))
			.containsExactly(new Found(alias, "/draft/nodes/" + keyInThePath, "invalid-alias"));
	}

	static Stream<Arguments> incorrectAliases() {
		return Stream.concat(
				Stream.of("", "1_request", "_request", "-request", "get tickets", "get.tickets", "\u00FCbung", "global",
						"webhook", "run", "a".repeat(101)).map(alias -> arguments(alias, alias)),
				Stream.of(arguments("get/tickets~1", "get~1tickets~01")));
	}

	@Test
	void examineGivesEachErrorWhenTwoNodesBreakTwoRules() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("request_1", "{ \"type\": \"request\", \"method\": \"GET\" }");
		nodes.put("loop_1", loop(", \"concurrency\": 51"));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactlyInAnyOrder(
				new Found("request_1", "/draft/nodes/request_1/url", "missing-field"),
				new Found("loop_1", "/draft/nodes/loop_1/concurrency", "outside-limits"));
	}

	@Test
	void examineGivesEachErrorWhenOneNodeBreaksThreeRules() {
		assertThat(errorsOfNode(
				"{ \"type\": \"request\", \"method\": 5, \"colour\": \"red\", \"request\": { \"headers\": {} } }"))
			.containsExactlyInAnyOrder(new Found(ALIAS, NODE + "/method", "wrong-type"),
					new Found(ALIAS, NODE + "/colour", "unknown-field"),
					new Found(ALIAS, NODE + "/url", "missing-field"),
					new Found(ALIAS, NODE + "/request/headers", "unknown-field"));
	}

	@ParameterizedTest(name = "{0} errors")
	@CsvSource({ "99, 99", "100, 100", "101, 100", "250, 100" })
	void examineGives100ErrorsOrLessWhenEachNodeHasAnError(int nodesWithAnError, int errors) {
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int i = 0; i < nodesWithAnError; i++) {
			nodes.put("if_" + i, "{ \"type\": \"if\" }");
		}

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).hasSize(errors)
			.allMatch(error -> error.code().equals("missing-field"));
	}

	/**
	 * Each JSON Pointer repeats the long key around the errors, so without a limit a body of a few MB gives a response
	 * that is many times larger. The first error is always in the result.
	 */
	@Test
	void examineGivesFewerErrorsWhenTheirPathsAreVeryLong() {
		String longKey = "k".repeat(40_000);
		String unknownMarkers = IntStream.range(0, 100)
			.mapToObj(i -> "\"$oc_" + i + "\": 1")
			.collect(Collectors.joining(", ", "{ ", " }"));

		List<Found> errors = errorsOfNode(requestWithBody("{ \"" + longKey + "\": " + unknownMarkers + " }"));

		assertThat(errors).hasSizeBetween(1, 99).allMatch(error -> error.code().equals("unknown-marker"));
		assertThat(errors.stream().mapToInt(error -> error.path().length()).sum()).isLessThan(1_100_000);
	}

	/** An object with only the key {@code $oc_expr} and a text is an expression at each depth of a request. */
	@Test
	void examineGivesNoErrorWhenARequestHasExpressions() {
		String expression = "{ \"$oc_expr\": \"{#webhook.body.$.id}\" }";

		assertThat(errorsOfNode(request(", \"request\": { \"query\": { \"id\": " + expression + " }, \"header\": { \"X-Id\": "
				+ expression + " }, \"body\": { \"list\": [ " + expression + " ] } }"))).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{ "body": { "$oc_code": "a" } }                 | body/$oc_code
			{ "body": [ 1, { "a": { "$oc_expression": "a" } } ] } | body/1/a/$oc_expression
			{ "body": { "a/b": { "$oc_x": 5 } } }           | body/a~1b/$oc_x
			{ "query": { "id": { "$oc_var": "a" } } }       | query/id/$oc_var
			{ "header": { "X-Id": { "$oc_var": "a" } } }    | header/X-Id/$oc_var
			""")
	void examineGivesUnknownMarkerWhenAnObjectHasAnotherOcKey(String request, String path) {
		assertThat(errorsOfNode(request(", \"request\": " + request)))
			.containsExactly(new Found(ALIAS, NODE + "/request/" + path, "unknown-marker"));
	}

	@Test
	void examineGivesWrongTypeWhenAnExpressionIsNoText() {
		assertThat(errorsOfNode(requestWithBody("{ \"id\": { \"$oc_expr\": 5 } }")))
			.containsExactly(new Found(ALIAS, NODE + "/request/body/id/$oc_expr", "wrong-type"));
	}

	@Test
	void examineGivesOneErrorInTheObjectWhenAnExpressionHasAnotherKey() {
		assertThat(errorsOfNode(requestWithBody("{ \"id\": { \"$oc_expr\": \"1 == 1\", \"else\": 5 } }"))).singleElement()
			.returns(ALIAS, Found::alias)
			.satisfies(error -> assertThat(error.path()).startsWith(NODE + "/request/body/id"));
	}

	/** The database gives a meaning to these keys, but a body of a request can have each of them. */
	@Test
	void examineGivesNoErrorWhenABodyHasAKeyWithAMeaningForMongoDb() {
		assertThat(errorsOfNode(requestWithBody("""
				{ "a.b": 1, "$set": 2, "_class": "java.lang.String", "%": 3, "": 4, "$ref": "users", "$id": 5 }
				"""))).isEmpty();
	}

	/**
	 * The draft is the first level, and each object and each list in it is 1 level more. The nodes, the node and the
	 * request of the node are the levels 2 to 4, so 96 lists in each other as the body end at the level 100.
	 */
	@Test
	void examineGivesNoErrorWhenTheDraftHas100Levels() {
		assertThat(errorsOfNode(requestWithBody("[".repeat(96) + "]".repeat(96)))).isEmpty();
	}

	@Test
	void examineGivesOutsideLimitsWhenTheDraftHas101Levels() {
		assertThat(errorsOfNode(requestWithBody("[".repeat(97) + "]".repeat(97)))).singleElement()
			.returns("outside-limits", Found::code)
			.satisfies(error -> assertThat(error.path()).startsWith("/draft"));
	}

	/** The JSON reader does not give so many levels, but a workflow can also come from another source. */
	@Test
	void examineGivesOutsideLimitsWhenTheDraftHas100000Levels() {
		List<Object> body = List.of();
		for (int i = 0; i < 100_000; i++) {
			body = List.of(body);
		}
		Map<String, Object> node = Map.of("type", "request", "method", "POST", "url", "https://api.example.com", "request",
				Map.of("body", body));
		Map<String, Object> draft = Map.of("nodes", Map.of(ALIAS, node), "order", List.of(Map.of("alias", ALIAS)));

		assertThat(found(WorkflowRules.examine(new WorkflowBody(Map.of("name", "Deep", "draft", draft)))))
			.singleElement()
			.returns("outside-limits", Found::code)
			.satisfies(error -> assertThat(error.path()).startsWith("/draft"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { DIGITS_34, "-" + DIGITS_34, "1.234567890123456789012345678901234", "1E+6111",
			"1E-6176", "0", "1.50" })
	void examineGivesNoErrorWhenANumberHas34DigitsOrLess(String number) {
		assertThat(errorsOfNode(requestWithBody("{ \"count\": " + number + " }"))).isEmpty();
	}

	/** The last 2 numbers have 1 digit and an exponent that the database cannot keep. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { DIGITS_34 + "5", "-" + DIGITS_34 + "5", "1.2345678901234567890123456789012345", "1E+7000",
			"1E-7000" })
	void examineGivesOutsideLimitsWhenTheDatabaseCannotKeepANumber(String number) {
		assertThat(errorsOfNode(requestWithBody("{ \"list\": [ 1, " + number + " ] }")))
			.containsExactly(new Found(ALIAS, NODE + "/request/body/list/1", "outside-limits"));
	}

	/**
	 * Each number has 1 or 2 digits, and the database does not refuse it. It only adds or removes zeros at the end, or
	 * it gives a zero another exponent, so a read would not give the number of the body.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "1E+6144", "1E+6112", "1.0E-6176", "0E+7000" })
	void examineGivesOutsideLimitsWhenTheDatabaseChangesTheDigitsOrTheExponentOfANumber(String number) {
		assertThat(errorsOf(WorkflowFixture.withRequestBody("{ \"list\": [ 1, " + number + " ] }")))
			.containsExactly(new Found("request_1", "/draft/nodes/request_1/request/body/list/1", "outside-limits"));
	}

	@Test
	void examineGivesOutsideLimitsWhenANumberOfTheLayoutHas35Digits() {
		String workflow = WorkflowFixture.withEachNodeType().toString().replace("\"x\":80", "\"x\":" + DIGITS_34 + "5");

		assertThat(errorsOf(workflow)).singleElement()
			.returns("/draft/layout/getTickets_1/x", Found::path)
			.returns("outside-limits", Found::code);
	}

	@Test
	void examineGivesControlCharacterWhenAKeyHoldsTheCharacterNul() {
		assertThat(errorsOfNode(requestWithBody("{ \"list\": [ { \"a\\u0000b\": 1 } ] }"))).singleElement()
			.returns(ALIAS, Found::alias)
			.returns("control-character", Found::code)
			.satisfies(error -> assertThat(error.path()).startsWith(NODE + "/request/body/list/0"));
	}

	/** The limit is only for a key: the database keeps the character in a text. */
	@Test
	void examineGivesNoErrorWhenATextOfABodyHoldsTheCharacterNul() {
		assertThat(errorsOfNode(requestWithBody("{ \"text\": \"a\\u0000b\" }"))).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("nodesWithHalfOfASurrogatePair")
	void examineGivesInvalidValueWhenATextOfANodeHasHalfOfASurrogatePair(String place, String node) {
		String workflow = WorkflowFixture.withNode(ALIAS, node).toString().replace("HALF", HALF_OF_A_PAIR);

		assertThat(errorsOf(workflow)).containsExactly(new Found(ALIAS, NODE + place, "invalid-value"));
	}

	static Stream<Arguments> nodesWithHalfOfASurrogatePair() {
		return Stream.of(arguments("/name", request(", \"name\": \"Send HALF\"")),
				arguments("/url", nodeWithUrl("request", "https://api.example.com/HALF")),
				arguments("/contentType", request(", \"contentType\": \"text/HALF\"")),
				arguments("/condition", "{ \"type\": \"if\", \"condition\": \"1 == 'HALF'\" }"),
				arguments("/items", "{ \"type\": \"loop\", \"items\": \"'HALF'\" }"),
				arguments("/request/query/state", request(", \"request\": { \"query\": { \"state\": \"HALF\" } }")),
				arguments("/request/header/X-Trace",
						request(", \"request\": { \"header\": { \"X-Trace\": \"HALF\" } }")),
				arguments("/request/body", requestWithBody("\"HALF\"")),
				arguments("/request/body/list/1", requestWithBody("{ \"list\": [ \"a\", \"HALF\" ] }")),
				arguments("/request/body/note/$oc_expr",
						requestWithBody("{ \"note\": { \"$oc_expr\": \"'HALF'\" } }")),
				arguments("/url/$oc_script/code", "{ \"type\": \"request\", \"method\": \"GET\","
						+ " \"url\": { \"$oc_script\": { \"code\": \"return 'HALF';\" } } }"),
				arguments("/condition/$oc_script/inputs/state", "{ \"type\": \"if\", \"condition\": { \"$oc_script\": {"
						+ " \"inputs\": { \"state\": \"HALF\" }, \"code\": \"return true;\" } } }"),
				arguments("/request/body/note/$oc_script/code",
						requestWithBody("{ \"note\": { \"$oc_script\": { \"code\": \"return 'HALF';\" } } }")));
	}

	/** Only a first half with the second half directly after it is a character. A text with 2 halves has 1 error. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\\ud83d", "\\ude00", "\\ud83db", "\\ude00\\ud83d" })
	void examineGivesInvalidValueWhenTheHalvesOfASurrogatePairAreNoCharacter(String text) {
		assertThat(errorsOf(WorkflowFixture.withRequestBody("{ \"text\": \"a" + text + "\" }")))
			.containsExactly(new Found("request_1", "/draft/nodes/request_1/request/body/text", "invalid-value"));
	}

	@Test
	void examineGivesInvalidValueWhenATextOfTheLayoutHasHalfOfASurrogatePair() {
		String workflow = WorkflowFixture.withEachNodeType()
			.toString()
			.replace("\"x\":80", "\"notes\":[\"" + HALF_OF_A_PAIR + "\"]");

		assertThat(errorsOf(workflow)).singleElement()
			.returns("/draft/layout/getTickets_1/notes/0", Found::path)
			.returns("invalid-value", Found::code);
	}

	/** The JSON reader refuses a body with such a key, but a workflow can also come from another source. */
	@Test
	void examineGivesInvalidValueWhenAKeyOfANodeAndAKeyOfTheLayoutHaveHalfOfASurrogatePair() {
		Map<String, Object> node = Map.of("type", "request", "method", "POST", "url", "https://api.example.com",
				"request", Map.of("body", List.of(Map.of("a\uD83D", 1))));
		Map<String, Object> draft = Map.of("nodes", Map.of(ALIAS, node), "order", List.of(Map.of("alias", ALIAS)),
				"layout", Map.of(ALIAS, Map.of("\uDE00b", 1)));

		assertThat(found(WorkflowRules.examine(new WorkflowBody(Map.of("name", "Keys", "draft", draft)))))
			.extracting(Found::path, Found::code)
			.containsExactlyInAnyOrder(tuple(NODE + "/request/body/0/a\uD83D", "invalid-value"),
					tuple("/draft/layout/" + ALIAS + "/\uDE00b", "invalid-value"));
	}

	@ParameterizedTest(name = "{1} {2}")
	@MethodSource("incorrectParts")
	void examineGivesTheErrorWhenAFieldOfTheBodyOrOfTheDraftIsIncorrect(String workflow, String path, String code) {
		assertThat(errorsOf(workflow)).containsExactly(new Found(null, path, code));
	}

	static Stream<Arguments> incorrectParts() {
		String nodes = "\"nodes\": { \"parallel_1\": { \"type\": \"parallel\" } }";
		String order = "\"order\": [ { \"alias\": \"parallel_1\", \"branches\": [ [], [] ] } ]";
		String draft = "\"draft\": { " + nodes + ", " + order + " }";
		return Stream.of(arguments("{ \"name\": \"A\" }", "/draft", "missing-field"),
				arguments("{ \"name\": \"A\", \"draft\": [] }", "/draft", "wrong-type"),
				arguments("{ \"name\": \"A\", " + draft + ", \"colour\": \"red\" }", "/colour", "unknown-field"),
				arguments("{ \"name\": \"A\", \"draft\": { " + nodes + ", " + order + ", \"edges\": [] } }",
						"/draft/edges", "unknown-field"),
				arguments("{ \"name\": \"A\", \"draft\": { \"order\": [] } }", "/draft/nodes", "missing-field"),
				arguments("{ \"name\": \"A\", \"draft\": { \"nodes\": [], \"order\": [] } }", "/draft/nodes",
						"wrong-type"),
				arguments("{ \"name\": \"A\", \"draft\": { \"nodes\": {}, \"order\": [] } }", "/draft/nodes",
						"outside-limits"),
				arguments("{ \"name\": \"A\", \"draft\": { " + nodes + " } }", "/draft/order", "missing-field"),
				arguments("{ \"name\": \"A\", \"draft\": { " + nodes + ", \"order\": {} } }", "/draft/order",
						"wrong-type"),
				arguments("{ \"name\": \"A\", \"draft\": { " + nodes + ", " + order + ", \"layout\": [] } }",
						"/draft/layout", "wrong-type"),
				arguments("{ " + draft + " }", "/name", "missing-field"),
				arguments("{ \"name\": 5, " + draft + " }", "/name", "wrong-type"),
				arguments("{ \"name\": \"\", " + draft + " }", "/name", "outside-limits"),
				arguments("{ \"name\": \"" + "a".repeat(101) + "\", " + draft + " }", "/name", "outside-limits"),
				arguments("{ \"name\": \"a\\tb\", " + draft + " }", "/name", "control-character"),
				arguments("{ \"name\": \"a" + HALF_OF_A_PAIR + "\", " + draft + " }", "/name", "invalid-value"),
				arguments("{ \"name\": \"A\", \"description\": \"" + HALF_OF_A_PAIR + "\", " + draft + " }",
						"/description", "invalid-value"),
				arguments("{ \"name\": \"A\", \"description\": 5, " + draft + " }", "/description", "wrong-type"),
				arguments("{ \"name\": \"A\", \"description\": \"" + "a".repeat(1001) + "\", " + draft + " }",
						"/description", "outside-limits"));
	}

	@Test
	void examineGivesNoErrorWhenTheNameHas100CharactersAndTheDescriptionHas1000() {
		ObjectNode workflow = WorkflowFixture.withNode(ALIAS, request(""));
		workflow.put("name", "a".repeat(100)).put("description", "a".repeat(1000));

		assertThat(errorsOf(workflow)).isEmpty();
	}

	/** Of the fields of a workflow, only the description permits null, so each other field with null has an error. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			/name        | { "name": null, "draft": { "nodes": { "a": { "type": "if", "condition": "true" } }, "order": [ { "alias": "a", "then": [], "else": [] } ] } }
			/draft       | { "name": "A", "draft": null }
			/draft/nodes | { "name": "A", "draft": { "nodes": null, "order": [] } }
			/draft/order | { "name": "A", "draft": { "nodes": { "a": { "type": "if", "condition": "true" } }, "order": null } }
			/draft/layout | { "name": "A", "draft": { "nodes": { "a": { "type": "if", "condition": "true" } }, "order": [ { "alias": "a", "then": [], "else": [] } ], "layout": null } }
			""")
	void examineGivesWrongTypeWhenAFieldOfTheWorkflowIsNull(String path, String workflow) {
		assertThat(errorsOf(workflow)).containsExactly(new Found(null, path, "wrong-type"));
	}

	/**
	 * The read form of a workflow has these fields, with null for a workflow without a description, so an HTTP client
	 * can send a read form as the body.
	 */
	@Test
	void examineGivesNoErrorWhenTheBodyHasEachFieldOfTheReadFormAndNoDescription() {
		ObjectNode workflow = WorkflowFixture.withNode(ALIAS, request(""));
		workflow.put("key", "6f1c2a")
			.putNull("description")
			.put("owner", "bob")
			.put("access", "view")
			.putArray("warnings");
		workflow.putObject("settings");
		workflow.putObject("appliedSettings").put("timeZone", "Europe/Berlin").put("maxDurationSeconds", 86_400);

		assertThat(errorsOf(workflow)).isEmpty();
	}

	private static String operation(String moreFields) {
		return "{ \"type\": \"operation\", \"connector\": \"6f1c2a\", \"method\": \"GET\","
				+ " \"url\": \"https://api.example.com/tickets\"" + moreFields + " }";
	}

	private static String request(String moreFields) {
		return "{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"https://api.example.com/tickets\"" + moreFields
				+ " }";
	}

	private static String requestWithBody(String body) {
		return request(", \"request\": { \"body\": " + body + " }");
	}

	private static String nodeWithUrl(String type, String url) {
		String connector = type.equals("operation") ? "\"connector\": \"6f1c2a\", " : "";
		return "{ \"type\": \"" + type + "\", " + connector + "\"method\": \"GET\", \"url\": \"" + url + "\" }";
	}

	private static String condition(String moreFields) {
		return "{ \"type\": \"if\", \"condition\": \"{#webhook.body.$.state} == 'open'\"" + moreFields + " }";
	}

	private static String loop(String moreFields) {
		return "{ \"type\": \"loop\", \"items\": \"{#webhook.body.$.tickets[*]}\"" + moreFields + " }";
	}

	/** The errors of a workflow with 1 node, whose alias is {@value #ALIAS}. */
	private static List<Found> errorsOfNode(String node) {
		return errorsOf(WorkflowFixture.withNode(ALIAS, node));
	}

	private static List<Found> errorsOf(ObjectNode workflow) {
		return errorsOf(workflow.toString());
	}

	private static List<Found> errorsOf(String workflow) {
		return found(WorkflowRules.examine(read(workflow)));
	}

	private static WorkflowBody read(String workflow) {
		return WorkflowBody.parse(workflow.getBytes(UTF_8)).orElseThrow();
	}

	private static List<Found> found(CheckResult result) {
		return result.errors()
			.stream()
			.map(error -> new Found(error.alias(), error.path(), error.code().code()))
			.toList();
	}

	/** An error with the text of its code, as a response gives it. */
	private record Found(String alias, String path, String code) {

	}

}
