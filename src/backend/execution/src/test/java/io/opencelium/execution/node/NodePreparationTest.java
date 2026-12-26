package io.opencelium.execution.node;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.reference.ReferencePath;
import io.opencelium.execution.reference.WorkflowReference.ScriptResult;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.testsupport.fixture.HashCodes;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.placesOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.getOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.prepared;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The preparation of a {@code request} node gives its request the fixed limits of the node type and the size limit of
 * the run. It refuses another node type and a request in which the engine cannot find the fields, so that no incorrect
 * request goes out. A refusal comes before each error of the node. The message of the refusal names the field of the part
 * in the node. It shows no value, because a value can be a credential.
 * <p>
 * An {@code operation} node has the same rules, and its connector accepts only the address of {@value #TICKETS}. The
 * preparation examines its address and each field without a placeholder of an item. The errors of a field with a
 * placeholder come at the send.
 * <p>
 * An OpenCelium user chooses the names in a body, the names of the items and the addresses of a connector. A preparation
 * ends in a short time also when many of them have 1 hash code.
 */
class NodePreparationTest {

	private static final String ALIAS = "createTicket_1";

	private static final String NODE = "/draft/nodes/createTicket_1";

	private static final String TICKETS = "https://tickets.example.com:443";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	/** 5 MB are 5,242,880 bytes. */
	@Test
	void prepareGives30SecondsTheTlsCertificateCheckAndTheSizeLimitOfTheRunWhenTheNodeIsARequestNode() {
		PreparedRequestNode prepared = prepared(action, node(ALIAS, """
				{ "type": "request", "method": "GET", "url": "https://tickets.example.com/tickets" }""",
				new PathLimits(5, 5, 1000)));

		assertEquals(new RequestLimits(Duration.ofSeconds(30), true, 5_242_880), prepared.limits());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("partsWithoutAnImplementation")
	void prepareThrowsIllegalArgumentExceptionWithTheFieldAndNoValueWhenTheActionCannotSendAPart(String part,
			String field, String json) {
		assertRefusal(field, json);
	}

	/** Each argument: the part, its field in the node, and the node. Each node has only 1 such part. */
	static Stream<Arguments> partsWithoutAnImplementation() {
		return Stream.of(
				arguments("a node type that sends no request", "type", """
						{ "type": "loop", "list": "hidden4711" }"""),
				arguments("a script node", "type", """
						{ "type": "script", "inputs": { "id": "hidden4711" }, "code": "return 'hidden4711' + id;" }"""),
				arguments("an operation node without its connector", "connector", """
						{ "type": "operation", "connector": "hidden4711", "operation": "createTicket", "method": "POST",
						  "url": "https://hidden4711.example.com/tickets" }"""),
				arguments("a path parameter without a value", "request.path",
						getOf("https://tickets.example.com/tickets/:hidden4711")),
				arguments("a request that is no object", "request", postWith("""
						"request": "hidden4711\"""")),
				arguments("an unknown marker in the body", "request.body", postWith("""
						"request": { "body": { "subject": { "$oc_other": "hidden4711" } } }""")));
	}

	/** The run has no value for such a text, so the node cannot execute. */
	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("textsWithAnIncorrectForm")
	void prepareThrowsIllegalArgumentExceptionWithTheFieldAndNoValueWhenAReferenceAnExpressionOrAScriptHasAnIncorrectForm(
			String field, String value, String json) {
		assertRefusal(field, node(ALIAS, json));
	}

	/** Each argument: the field, its JSON value, and the node. The URL and the media type cannot be an expression. */
	static Stream<Arguments> textsWithAnIncorrectForm() {
		List<String> references = List.of("{#createCI_1", "{#global}", "hidden4711 {#createCI_1", "hidden4711 {#global}");
		List<String> expressions = List.of("{ \"$oc_expr\": \"concat(\" }", "{ \"$oc_expr\": \"concat('hidden4711'\" }",
				"{ \"$oc_expr\": \"{#global} == 1\" }", "{ \"$oc_expr\": \"{#global} == 'hidden4711'\" }",
				"{ \"$oc_expr\": 7 }", "{ \"$oc_expr\": \"1 == 1\", \"note\": \"hidden4711\" }");
		List<String> scripts = List.of("{ \"$oc_script\": \"hidden4711\" }", "{ \"$oc_script\": { \"inputs\": {} } }",
				"{ \"$oc_script\": { \"code\": \"return 5;\", \"inputs\": \"hidden4711\" } }",
				"{ \"$oc_script\": { \"code\": \"return 5;\" }, \"note\": \"hidden4711\" }");
		return Stream.concat(
				references.stream()
					.flatMap(text -> Stream.of(
							arguments("url", text, getOf("https://tickets.example.com/" + text)),
							arguments("contentType", text,
									postWith("\"contentType\": " + jsonOf(text) + ", \"request\": { \"body\": 7 }")))),
				Stream.of(references.stream().map(text -> jsonOf(text)), expressions.stream(), scripts.stream())
					.flatMap(values -> values)
					.flatMap(value -> Stream.of(
							arguments("request.path", value, """
									{
									  "type": "request", "method": "GET",
									  "url": "https://tickets.example.com/tickets/:ticketId",
									  "request": { "path": { "ticketId": %s } }
									}""".formatted(value)),
							arguments("request.query", value,
									postWith("\"request\": { \"query\": { \"state\": " + value + " } }")),
							arguments("request.header", value, withHeader("\"X-Team\": " + value)),
							arguments("request.body", value,
									postWith("\"request\": { \"body\": { \"tags\": [ " + value + " ] } }")))));
	}

	/** Each node also has the method {@code TRACE}, which is an error of its own. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("partsNextToAnIncorrectMethod")
	void prepareThrowsIllegalArgumentExceptionAndGivesNoErrorWhenANodeWithAnErrorHasAPartThatTheActionCannotSend(
			String part, String field, String json) {
		assertRefusal(field, json);
	}

	/** Each argument: the part, its field in the node, and the node. */
	static Stream<Arguments> partsNextToAnIncorrectMethod() {
		return Stream.of(
				arguments("a path parameter without a value", "request.path",
						traceOf("https://tickets.example.com/tickets/:hidden4711", "{}")),
				arguments("a path parameter that the URL does not name", "request.path",
						traceOf("https://tickets.example.com/tickets/:ticketId", """
								{ "path": { "ticketId": 7, "id": "hidden4711" } }""")),
				arguments("a full path that is a text", "request.path", traceWith("\"path\": \"hidden4711\"")),
				arguments("a full query that is a list", "request.query", traceWith("\"query\": [ \"hidden4711\" ]")),
				arguments("a full query that is an expression", "request.query",
						traceWith("\"query\": { \"$oc_expr\": \"'hidden4711'\" }")),
				arguments("an unknown marker in a query parameter", "request.query",
						traceWith("\"query\": { \"state\": { \"$oc_other\": \"hidden4711\" } }")),
				arguments("a full header that is null", "request.header", traceWith("\"header\": null")),
				arguments("an unknown marker in a header", "request.header",
						traceWith("\"header\": { \"X-Team\": { \"$oc_other\": \"hidden4711\" } }")));
	}

	/** Each node also has the method {@code TRACE}, and a placeholder of an item next to the part. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("partsOfAnOperationNode")
	void prepareThrowsIllegalArgumentExceptionWithTheFieldAndNoValueWhenTheActionCannotSendAPartOfAnOperationNode(
			String part, String field, String url, String fields) {
		assertRefusal(field, node(ALIAS, operationOf("TRACE", url, fields), aConnector().build()));
	}

	/** Each argument: the part, its field in the node, the URL, and the other fields of the node. */
	static Stream<Arguments> partsOfAnOperationNode() {
		return Stream.of(
				arguments("a path parameter without a value", "request.path", "{url}/:hidden4711",
						"\"request\": {}"),
				arguments("a path parameter that is only in a placeholder", "request.path", "{url}/{tenant:id}", """
						"request": { "path": { "id": "hidden4711" } }"""),
				arguments("an unknown marker in the body", "request.body", "{url}/tickets", """
						"request": { "body": { "team": "{team}", "note": { "$oc_other": "hidden4711" } } }"""));
	}

	/**
	 * A quoted text of an expression is no reference, and no other name of a global variable is secret. The secret has no
	 * address here, so a reference to it would give the error {@code new-address}.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"{#global.team}\"", "\"{#getTicket_1.rs.body.$.hidden4711}\"",
			"\"Use {##global.hidden4711}\"", "{ \"$oc_expr\": \"{#global.team} orElse 'none'\" }",
			"{ \"$oc_expr\": \"'{#global.hidden4711}'\" }" })
	void prepareGivesThePreparedNodeWhenNoReferenceOfTheNodeNamesASecretGlobalVariable(String value) {
		NodeInput node = node(ALIAS, withHeader("\"X-Team\": " + value));

		NodePreparationResult result = action.prepare(withSecretVariable(node, HIDDEN));

		assertInstanceOf(PreparedNode.class, result);
	}

	/** The run must know each result that the node reads, so that the execution data keep it. */
	@Test
	void prepareGivesThePreparedNodeWithEachReferenceWhenItsFieldsReadTheResultsOfScripts() {
		PreparedNode prepared = preparedOperation(action, node(ALIAS, """
				{
				  "type": "request", "method": "POST",
				  "url": "https://tickets.example.com/{#script_1.result.$.area}/:id",
				  "contentType": "{#script_1.result.$.format}",
				  "request": {
				    "path": { "id": "{#script_2.result.$.id}" },
				    "query": { "state": "{#script_2.result.$.state?}" },
				    "header": { "X-Source": "{#script_1.result.$.system}-{#script_3.result.$.version}" },
				    "body": { "items": "{#script_4.result}",
				              "many": { "$oc_expr": "{#script_1.result.$.open} > 10" } }
				  }
				}"""));

		assertEquals(
				Set.of(result("script_1", "$.area", false), result("script_1", "$.format", false),
						result("script_2", "$.id", false), result("script_2", "$.state", true),
						result("script_1", "$.system", false), result("script_3", "$.version", false),
						result("script_4", "$", false), result("script_1", "$.open", false)),
				Set.copyOf(prepared.references()));
	}

	/** The node gives no start value, and these paging kinds need none. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("paginationsWithoutAStartValue")
	void prepareGivesThePreparedNodeWhenThePagesGiveTheNextValue(String kind, Pagination pagination) {
		assertInstanceOf(PreparedNode.class, action
			.prepare(node(ALIAS, operationOf("{url}/tickets"), aConnector().withPagination(pagination).build())));
	}

	/** Each argument: the paging kind and the pagination. */
	static Stream<Arguments> paginationsWithoutAStartValue() {
		return Stream.of(
				arguments("cursor",
						new Pagination("cursor", "after", null, null, "body.$.next", "body.$.items", null, null)),
				arguments("link", new Pagination("link", null, null, null, "body.$.next", "body.$.items", null, null)));
	}

	/** With such a pagination, the list would end after its first page, and the node would give no error. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incompletePaginations")
	void prepareThrowsIllegalArgumentExceptionWithTheFieldOperationWhenThePaginationIsIncomplete(String description,
			Pagination pagination) {
		assertRefusal("operation",
				node(ALIAS, operationOf("{url}/hidden4711"), aConnector().withPagination(pagination).build()));
	}

	/** Each argument: a description and the pagination. */
	static Stream<Arguments> incompletePaginations() {
		return Stream.of(
				arguments("a cursor without the path of the next value",
						new Pagination("cursor", "after", null, null, null, "body.$.items", null, null)),
				arguments("a cursor without a target",
						new Pagination("cursor", null, null, null, "body.$.next", "body.$.items", null, null)),
				arguments("a link without the path of the next value",
						new Pagination("link", null, null, null, null, "body.$.items", null, null)),
				arguments("an unknown paging kind",
						new Pagination("hidden4711", "after", null, null, "body.$.next", "body.$.items", null, null)));
	}

	@Test
	void prepareGivesTheAliasAndThePathOfTheNodeWhenTheNodeIsAnOperationNode() {
		PreparedNode prepared = preparedOperation(action,
				node(ALIAS, operationOf("{url}/tickets"), aConnector().build()));

		assertAll(() -> assertEquals("createTicket_1", prepared.alias()),
				() -> assertEquals("/draft/nodes/createTicket_1", prepared.path()));
	}

	/** Each field of the node is fixed, and each one is incorrect. */
	@Test
	void prepareGivesTheErrorsInTheOrderOfTheRequestWhenEachFieldOfAnOperationNodeIsIncorrect() {
		NodePreparationResult result = action.prepare(node(ALIAS, operationOf("TRACE",
				"https://ada@tickets.example.com/tickets/:id", """
						"contentType": "application/x-www-form-urlencoded; note=\\"€\\"",
						"request": { "path": { "id": ".." }, "query": { "filter": {} }, "header": { "X-Team": [] },
						             "body": { "tags": [ [ "blue" ] ] } }"""),
				aConnector().build()));

		assertEquals(List.of(NODE + "/method INCORRECT_VALUE", NODE + "/url INCORRECT_VALUE",
				NODE + "/contentType INCORRECT_VALUE", NODE + "/request/path/id INCORRECT_VALUE",
				NODE + "/request/query/filter WRONG_TYPE", NODE + "/request/header/X-Team WRONG_TYPE",
				NODE + "/request/body/tags WRONG_TYPE"), placesOf(result));
	}

	/** The item {@code room} has no value, so the path parameter {@code room} is empty at the send. */
	@Test
	void prepareGivesOnlyTheErrorOfTheFixedFieldWhenAFieldWithAPlaceholderIsIncorrectToo() {
		NodePreparationResult result = action.prepare(node(ALIAS, operationOf("GET", "{url}/:room/:id", """
				"request": { "path": { "room": "{room}", "id": "" } }"""), aConnector().build()));

		assertOnlyError(NODE + "/request/path/id", NodeErrorCode.INCORRECT_VALUE, result);
	}

	/** Such a brace is a part of the text, so the field is fixed. */
	@ParameterizedTest(name = "[{0}]")
	@ValueSource(strings = { "{hidden4711}\r\nX-Admin: 1", "{team hidden4711}\r\n", "{team\r\n", "\\{hidden4711}\r\n" })
	void prepareGivesTheErrorOfTheHeaderWhenTheBracesOfItsValueNameNoItem(String value) {
		NodePreparationResult result = action.prepare(node(ALIAS, operationOf("GET", "{url}/tickets",
				"\"request\": { \"header\": { \"X-Team\": " + jsonOf(value) + " } }"), aConnector().build()));

		assertOnlyError(NODE + "/request/header/X-Team", NodeErrorCode.INCORRECT_VALUE, result);
	}

	/** Placeholders are only in the values, so the braces are a part of the method, of the names and of the texts. */
	@Test
	void prepareGivesTheErrorsOfTheMethodAndOfTheHeaderNameWhenTheyHaveAPlaceholder() {
		NodePreparationResult result = action.prepare(node(ALIAS, operationOf("{team}", "{url}/tickets", """
				"request": { "header": { "X-{team}": "new" } }"""), aConnector().build()));

		assertEquals(List.of(NODE + "/method INCORRECT_VALUE", NODE + "/request/header/X-{team} INCORRECT_VALUE"),
				placesOf(result));
	}

	/** The value of the placeholder cannot make the JSON type correct, so the error comes before the first request. */
	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("incorrectValuesWithAPlaceholder")
	void prepareGivesWrongTypeWhenAnIncorrectValueHasAPlaceholderInItOrNextToIt(String path, String value) {
		NodePreparationResult result = action.prepare(node(ALIAS, operationOf("GET", "{url}/tickets/:ticketId", """
				"request": { "path": { "ticketId": PATH }, "query": { "tag": QUERY }, "header": { "X-Team": HEADER } }"""
			.replace("PATH", path.startsWith("path") ? value : "7")
			.replace("QUERY", path.startsWith("query") ? value : "7")
			.replace("HEADER", path.startsWith("header") ? value : "7")), aConnector().build()));

		assertOnlyError(NODE + "/request/" + path, NodeErrorCode.WRONG_TYPE, result);
	}

	/** Each argument: the path of the field in the request, and its JSON value. */
	static Stream<Arguments> incorrectValuesWithAPlaceholder() {
		return Stream.of(arguments("path/ticketId", "[ \"{team}\" ]"),
				arguments("path/ticketId", "{ \"id\": \"{team}\" }"), arguments("header/X-Team", "[ \"{team}\" ]"),
				arguments("header/X-Team", "{ \"id\": \"{team}\" }"), arguments("query/tag", "{ \"id\": \"{team}\" }"),
				arguments("query/tag", "[ [ \"{team}\" ] ]"), arguments("query/tag", "[ \"{team}\", {} ]"));
	}

	@Test
	void prepareEndsInAShortTimeWhenManyNamesOfTheBodyHaveOneHashCode() {
		String body = HashCodes.textsWithOneHashCode(131_072)
			.map(name -> "\"" + name + "\": 7")
			.collect(Collectors.joining(", ", "{ ", " }"));
		NodeInput node = node(ALIAS, postWith("\"request\": { \"body\": " + body + " }"));

		assertTimeoutPreemptively(Duration.ofSeconds(5), () -> prepared(action, node));
	}

	/** The time includes the copy of the public values in the connector. */
	@Test
	void prepareEndsInAShortTimeWhenManyItemsOfTheConnectorHaveOneHashCode() {
		NodeConnector connector = aConnector().build();
		List<String> names = HashCodes.textsWithOneHashCode(131_072).toList();
		List<ConfigItem> config = Stream
			.concat(connector.config().stream(),
					names.stream().map(name -> new ConfigItem(name, "public", null, null, null, null)))
			.toList();
		Map<String, String> publicValues = new HashMap<>(connector.publicValues());
		names.forEach(name -> publicValues.put(name, "blue"));

		assertTimeoutPreemptively(Duration.ofSeconds(5),
				() -> preparedOperation(action, node(ALIAS, operationOf("{url}/tickets"),
						new NodeConnector(config, connector.authentication(), connector.operation(), publicValues,
								connector.acceptedAddresses(), connector.limits()))));
	}

	/** The time includes the copy of the addresses in the connector. */
	@Test
	void prepareEndsInAShortTimeWhenManyAddressesOfTheConnectorHaveOneHashCode() {
		NodeConnector connector = aConnector().build();
		Set<String> addresses = new HashSet<>(connector.acceptedAddresses());
		HashCodes.textsWithOneHashCode(131_072).forEach(host -> addresses.add("https://" + host + ".example.com:443"));

		assertTimeoutPreemptively(Duration.ofSeconds(5),
				() -> preparedOperation(action, node(ALIAS, operationOf("{url}/tickets"),
						new NodeConnector(connector.config(), connector.authentication(), connector.operation(),
								connector.publicValues(), addresses, connector.limits()))));
	}

	/** The connector of {@link NodeConnectorFixture} for a system that no test reaches: the preparation sends nothing. */
	private static NodeConnectorFixture aConnector() {
		return NodeConnectorFixture.aConnector(TICKETS);
	}

	private static ScriptResult result(String alias, String path, boolean optional) {
		return new ScriptResult(alias, List.of(), new ReferencePath(path, List.of()), optional);
	}

	/** Asserts that the preparation refuses the {@code request} node with the field. */
	private void assertRefusal(String field, String json) {
		assertRefusal(field, node(ALIAS, json));
	}

	/** Asserts that the preparation refuses the node with the field, and that the exception shows no value. */
	private void assertRefusal(String field, NodeInput node) {
		IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class, () -> action.prepare(node));

		assertAll(
				() -> assertEquals("The engine cannot send the field " + field + " of the node createTicket_1.",
						refusal.getMessage()),
				() -> assertFalse(withItsCauses(refusal).contains(HIDDEN), "a value of the node in the exception"));
	}

	/** @param header the name and the value of 1 header, as JSON */
	private static String withHeader(String header) {
		return postWith("\"request\": { \"header\": { " + header + " } }");
	}

	/** @param parts the parts of the field {@code request}, as JSON */
	private static String traceWith(String parts) {
		return traceOf("https://tickets.example.com/tickets", "{ " + parts + " }");
	}

	/** @param request the field {@code request}, as JSON */
	private static String traceOf(String url, String request) {
		return "{ \"type\": \"request\", \"method\": \"TRACE\", \"url\": \"" + url + "\", \"request\": " + request + " }";
	}

	/** A log line can show the input of the preparation. */
	@Test
	void nodeInputToStringShowsNoUrlNoHeaderAndNoBody() {
		String text = node(ALIAS, """
				{ "type": "request", "method": "POST", "url": "https://tickets.example.com/hidden-path",
				  "request": { "header": { "X-Team": "hidden-header" }, "body": { "subject": "hidden-body" } } }""")
			.toString();

		assertAll(() -> assertFalse(text.contains("hidden-path"), "the URL in " + text),
				() -> assertFalse(text.contains("hidden-header"), "the header in " + text),
				() -> assertFalse(text.contains("hidden-body"), "the body in " + text));
	}

	/** A log line can show the connector, and a public value can also be confidential, for example an internal URL. */
	@Test
	void nodeConnectorToStringShowsNoValueOfAnItem() {
		String text = aConnector().withPublicItem("team", "hidden-team")
			.withPrivateItem("greeting", "hidden-greeting")
			.build()
			.toString();

		assertAll(() -> assertFalse(text.contains("hidden-team"), "a public value in " + text),
				() -> assertFalse(text.contains("tickets.example.com"), "the public URL in " + text),
				() -> assertFalse(text.contains("hidden-greeting"), "the text of a computed item in " + text));
	}

	/** The class and the message of the exception and of each of its causes, as a log shows them. */
	private static String withItsCauses(Throwable failure) {
		StringWriter text = new StringWriter();
		failure.printStackTrace(new PrintWriter(text, true));
		return text.toString();
	}

	/** The incorrect reference is in another text than the 2 secret global variables, so it does not hide their errors. */
	@Test
	void errorsOfGivesTheErrorsOfTheCorrectReferencesWhenAnotherTextHasAnIncorrectReference() {
		NodeInput node = withSecretVariable(node("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "query": { "key": "{#global.apiKey}" },
				               "body": { "key": "{#global.apiKey}", "id": "{#getTickets_1.body.$.id}" } } }"""), "apiKey",
				"https://api.example.com:443");

		assertEquals(List.of("/draft/nodes/request_1/request/body/key SECRET_PLACE",
				"/draft/nodes/request_1/request/query/key SECRET_PLACE"),
				action.errorsOf(node).stream().map(error -> error.path() + " " + error.code()).sorted().toList());
	}

	/**
	 * The secret global variable has no address of the node, and it is in the same 2 expressions as the incorrect reference.
	 * The position of its error counts in the text of the workflow, also after a very short incorrect reference.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "{#getTickets_1.body.$.id}, 34", "{#}, 12" })
	void errorsOfGivesTheErrorsOfTheSecretWhenItsExpressionAlsoHasAnIncorrectReference(String incorrect,
			int position) {
		String expression = "concat(" + incorrect + ", {#global.apiKey})";
		NodeInput node = withSecretVariable(node("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "header": { "X-Key": { "$oc_expr": "EXPRESSION" } },
				               "body": { "key": { "$oc_expr": "EXPRESSION" } } } }""".replace("EXPRESSION", expression)),
				"apiKey", "https://mail.example.com:443");

		assertEquals(
				List.of("/draft/nodes/request_1/request/body/key/$oc_expr SECRET_PLACE " + position,
						"/draft/nodes/request_1/url NEW_ADDRESS null"),
				action.errorsOf(node)
					.stream()
					.map(error -> error.path() + " " + error.code() + " " + error.position())
					.sorted()
					.toList());
	}

}
