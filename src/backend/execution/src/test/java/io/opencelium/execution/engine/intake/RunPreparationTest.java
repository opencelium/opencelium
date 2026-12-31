package io.opencelium.execution.engine.intake;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.aConnector;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.login;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.getOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.AN_HOUR_BEFORE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The preparation examines the full workflow of a run and gives all its mistakes together, 100 or less:
 * <ul>
 * <li>a field that needs no value of the run and is incorrect, with the code that the request of a node gives. The field
 * of an {@code operation} node is examined with the public values, the accepted addresses, the authentication steps and the
 * pagination of its connector.</li>
 * <li>a secret global variable outside a header of a {@code request} node, with {@code secret-place}: in another field of
 * a node, in the condition of an IF and in the items of a LOOP. In a header of a node with another address, the code is
 * {@code new-address}.</li>
 * <li>an expression or a reference that the engine cannot read, with the code of the same mistake at the save of a
 * workflow</li>
 * <li>a script, with {@code script-not-supported}: a script node, or an object with only the key {@code $oc_script} at
 * a place that permits one. The run has this error 1 time for all its scripts, so it has no alias and no path. The engine
 * of these tests has no script engine; {@link RunScriptPreparationTest} has the tests with one.</li>
 * </ul>
 * It also examines a node that the run possibly does not reach. A mistake hides no other one, also in 1 text.
 * <p>
 * The connector {@code tickets} is the one of {@link NodeConnectorFixture}, and it accepts only the address
 * {@value #TICKETS}. The secret global variable {@code token} accepts the address {@value #MAIL}.
 * <p>
 * Each other error has the alias of its node, the JSON Pointer of the part, a code and a message. Only 2 kinds of errors
 * have a position in the text of an expression: an error of the expression itself, and {@code secret-place}, with the
 * position of the reference to the secret. An error of a reference in an expression that the engine cannot read has none,
 * the same as at a save. No error shows a value of the workflow or a text of a script. The values with a mistake and the
 * code of the scripts have the text {@code hidden4711}, and each comparison looks for it.
 */
class RunPreparationTest {

	private static final String TICKETS = "https://tickets.example.com:443";

	private static final String MAIL = "https://mail.example.com:443";

	private static final Pagination BY_OFFSET = new Pagination("offset", "startAt", null, null, null, "body.$.items",
			"body.$.total", null);

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	/** The error of the full run, without an alias and without a path. */
	private static final String SCRIPT_NOT_SUPPORTED = "null null script-not-supported";

	private static final String SMALL_SCRIPT = "{ \"$oc_script\": { \"code\": \"return 5;\" } }";

	/** A correct script with 2 inputs. A save accepts the start of a reference as a part of the code. */
	private static final String SCRIPT = """
			{ "$oc_script": { "code": "return '{#hidden4711' + id;",
			                  "inputs": { "id": "{#getTickets_1.rs.body.$.id}",
			                              "open": [ { "$oc_expr": "{#getTickets_1.rs.body.$.state} == 'open'" } ] } } }""";

	private final RunPreparation preparation = new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS),
			Optional.empty());

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void errorsOfGivesNoErrorWhenAWorkflowWithAnIfAndAParallelIsCorrect() {
		assertErrors(errorsOf(WorkflowFixture.withAnIfAndAParallel()));
	}

	/** The escape gives the text <code>{#</code>, and a quoted text of an expression is only a text. */
	@Test
	void errorsOfGivesNoErrorWhenATextOnlyLooksLikeAReferenceToAnUnknownNode() {
		assertErrors(errorsOf(WorkflowFixture.withAnIfAndAParallel().withRequestBody("sendReport_1", """
				[ "{##hidden4711.rs.body.$.id}", { "$oc_expr": "'{#hidden4711.rs.body.$.id}'" } ]""")));
	}

	/** Each node has only this mistake. */
	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("incorrectFields")
	void errorsOfGivesTheCodeOfTheRequestWhenAFixedFieldIsIncorrect(String field, String code, String node) {
		assertErrors(errorsOf(WorkflowFixture.withAnIfAndAParallel().withNode("sendReport_1", node)),
				"sendReport_1 /draft/nodes/sendReport_1" + field + " " + code);
	}

	/** Each argument: the path of the field in the node, the code, and the node. */
	static Stream<Arguments> incorrectFields() {
		return Stream.of(arguments("/method", "incorrect-value", """
				{ "type": "request", "method": "(hidden4711)", "url": "https://mail.example.com/reports" }"""),
				arguments("/url", "no-address", getOf("hidden4711/reports")),
				arguments("/contentType", "unknown-format",
						postWith("\"contentType\": \"application/xml\", \"request\": { \"body\": \"<id>hidden4711</id>\" }")),
				arguments("/request/path/id", "incorrect-value", """
						{ "type": "request", "method": "GET", "url": "https://mail.example.com/reports/:id",
						  "request": { "path": { "id": "" } } }"""),
				arguments("/request/query/filter", "wrong-type",
						postWith("\"request\": { \"query\": { \"filter\": { \"state\": \"hidden4711\" } } }")),
				arguments("/request/header/X-Team", "incorrect-value",
						postWith("\"request\": { \"header\": { \"X-Team\": \"hidden4711\\r\\nX-Admin: 1\" } }")));
	}

	/** Each node has only this mistake. A protected item gives no address. */
	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("incorrectFieldsOfAnOperation")
	void errorsOfGivesTheCodeOfTheRequestWhenAFixedFieldOfAnOperationNodeIsIncorrect(String field, String code,
			String node) {
		assertErrors(errorsOf(withTheConnector(aConnector(TICKETS)).withNode("sendReport_1", node)),
				"sendReport_1 /draft/nodes/sendReport_1" + field + " " + code);
	}

	/** Each argument: the path of the field in the node, the code, and the node. */
	static Stream<Arguments> incorrectFieldsOfAnOperation() {
		return Stream.of(arguments("/method", "incorrect-value", operationOf("TRACE", "{url}/reports", "\"request\": {}")),
				arguments("/url", "new-address", operationOf("https://hidden4711.example.com/reports")),
				arguments("/url", "no-address", operationOf("{password}/hidden4711")),
				arguments("/contentType", "unknown-format", operationOf("POST", "{url}/reports", """
						"contentType": "application/xml", "request": { "body": "<id>hidden4711</id>" }""")),
				arguments("/request/path/id", "incorrect-value", operationOf("GET", "{url}/reports/:id", """
						"request": { "path": { "id": "" } }""")),
				arguments("/request/query/filter", "wrong-type", operationOf("GET", "{url}/reports", """
						"request": { "query": { "filter": { "state": "hidden4711" } } }""")),
				arguments("/request/header/X-Team", "incorrect-value", operationOf("GET", "{url}/reports", """
						"request": { "header": { "X-Team": "hidden4711\\r\\nX-Admin: 1" } }""")));
	}

	/** Without this error, the run sends its first requests, and the node with the authentication step then fails. */
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "https://hidden4711.example.com/login, new-address", "{password}/hidden4711, no-address" })
	void errorsOfGivesTheErrorAtTheConnectorWhenAnAuthenticationStepOfTheNodeHasNoAcceptedAddress(String url,
			String code) {
		assertErrors(
				errorsOf(withTheConnector(aConnector(TICKETS).withSteps(login(url))).withNode("sendReport_1",
						operationOf("GET", "{url}/reports", """
								"request": { "header": { "Authorization": "Bearer {token}" } }"""))),
				"sendReport_1 /draft/nodes/sendReport_1/connector " + code);
	}

	/**
	 * The operation of the invoker has the start value for a list in pages, until the node gives another one. A start value
	 * is a whole number, and the URL cannot have the parameter that the pagination sets. The URL has no placeholder there,
	 * because only a send examines the query of a URL with one.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectLists")
	void errorsOfGivesTheErrorOfThePaginationWhenTheListOfAnOperationNodeIsIncorrect(String description,
			String startValueOfTheInvoker, String url, String query, String expected) {
		NodeConnectorFixture connector = aConnector(TICKETS).withPagination(BY_OFFSET)
			.withRequest(new Request("GET", "{url}/reports", List.of(new Parameter("startAt", "query", "string", null, false,
					null, null, null, startValueOfTheInvoker)), List.of(), null));

		assertErrors(
				errorsOf(withTheConnector(connector).withOperation("sendReport_1", connector.operation())
					.withNode("sendReport_1",
							operationOf("GET", url, "\"request\": { \"query\": " + query + " }"))),
				"sendReport_1 /draft/nodes/sendReport_1" + expected);
	}

	/** Each argument: a description, the 2 start values with the URL between them, and the only error. */
	static Stream<Arguments> incorrectLists() {
		return Stream.of(
				arguments("the start value of the node", "0", "{url}/reports", "{ \"startAt\": \"hidden4711\" }",
						"/request/query/startAt incorrect-value"),
				arguments("the start value of the invoker", "hidden4711", "{url}/reports", "{}",
						"/request/query/startAt incorrect-value"),
				arguments("the parameter in the URL", "0", "https://tickets.example.com/reports?startAt=5", "{}",
						"/url incorrect-value"));
	}

	/** The run has the address of the secret in each case, so only the place is incorrect. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectPlacesOfASecret")
	void errorsOfGivesSecretPlaceWhenASecretGlobalVariableIsOutsideAHeaderOfARequestNode(String field, Integer position,
			String node) {
		List<ReportedError> errors = errorsOf(withTheConnector(aConnector(TICKETS))
			.withSecretVariable("token", MAIL, TICKETS)
			.withNode("sendReport_1", node));

		assertErrors(errors, "sendReport_1 /draft/nodes/sendReport_1" + field + " secret-place");
		assertEquals(position, errors.getFirst().position());
	}

	/**
	 * Each argument: the path of the field in the node, the position of the reference in the text of the expression, and the
	 * node. The position is {@code null} outside an expression.
	 */
	static Stream<Arguments> incorrectPlacesOfASecret() {
		return Stream.of(arguments("/url", null, getOf("https://mail.example.com/hidden4711/{#global.token}")),
				arguments("/request/query/key", null, postWith("""
						"request": { "query": { "key": "{#global.token}" } }""")),
				arguments("/request/body/notes/0/$oc_expr", 21, postWith("""
						"request": { "body": { "notes": [ { "$oc_expr": "concat('hidden4711', {#global.token})" } ] } }""")),
				arguments("/request/header/X-Key", null, operationOf("GET", "{url}/reports", """
						"request": { "header": { "X-Key": "{#global.token}" } }""")));
	}

	/**
	 * No condition can have a secret, because the branch of the IF would show a part of it. So the run fails before its first
	 * request, also when the calculation possibly does not read the secret. The position is the one of the reference.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(quoteCharacter = '"',
			value = { "{#global.token} == 'hidden4711', 0", "'hidden4711' == {#global.token.$.key}, 16",
					"1 == 2 && {#global.token} exists, 10" })
	void errorsOfGivesSecretPlaceWhenASecretGlobalVariableIsInTheConditionOfAnIf(String condition, int position) {
		List<ReportedError> errors = errorsOf(WorkflowFixture.withAnIfAndAParallel()
			.withSecretVariable("token", MAIL)
			.withNode("if_1", "{ \"type\": \"if\", \"condition\": \"" + condition + "\" }"));

		assertErrors(errors, "if_1 /draft/nodes/if_1/condition secret-place");
		assertEquals(position, errors.getFirst().position());
	}

	/** The owner of the global variable can remove the address after the save of the workflow. */
	@Test
	void errorsOfGivesNewAddressWhenTheSecretInAHeaderDoesNotAcceptTheAddressOfItsNode() {
		assertErrors(errorsOf(WorkflowFixture.withAnIfAndAParallel()
			.withSecretVariable("token", MAIL)
			.withNode("sendReport_1", """
					{ "type": "request", "method": "POST", "url": "https://hidden4711.example.com/reports",
					  "request": { "header": { "Authorization": "Bearer {#global.token}" } } }""")),
				"sendReport_1 /draft/nodes/sendReport_1/url new-address");
	}

	@Test
	void errorsOfGivesEachMistakeWhenAnOperationNodeAndANodeWithASecretAreIncorrect() {
		assertErrors(
				errorsOf(withTheConnector(aConnector(TICKETS)).withSecretVariable("token", MAIL)
					.withNode("createCI_1", operationOf("TRACE", "https://hidden4711.example.com/objects", "\"request\": {}"))
					.withRequestBody("notify_1", "{ \"key\": \"{#global.token}\" }")),
				"createCI_1 /draft/nodes/createCI_1/method incorrect-value",
				"createCI_1 /draft/nodes/createCI_1/url new-address",
				"notify_1 /draft/nodes/notify_1/request/body/key secret-place");
	}

	/**
	 * 1 text has a reference that the engine cannot read and a secret at an incorrect place. When the run names only the
	 * first mistake, the next run fails again because of the second one.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWithAnIncorrectReferenceAndASecret")
	void errorsOfGivesBothMistakesWhen1TextHasAnIncorrectReferenceAndASecretAtAnIncorrectPlace(String field,
			String node) {
		String path = "sendReport_1 /draft/nodes/sendReport_1" + field;

		assertErrors(
				errorsOf(withTheConnector(aConnector(TICKETS)).withSecretVariable("token", MAIL, TICKETS)
					.withNode("sendReport_1", node)),
				path + " invalid-reference", path + " secret-place");
	}

	/** Each argument: the path of the text in the node, and the node. */
	static Stream<Arguments> textsWithAnIncorrectReferenceAndASecret() {
		return Stream.of(
				arguments("/url", getOf("https://mail.example.com/{#global.token}/{#getTickets_1.body.$.hidden4711}")),
				arguments("/request/body/note", postWith("""
						"request": { "body": { "note": "{#getTickets_1.body.$.hidden4711} {#global.token}" } }""")),
				arguments("/request/header/X-Key", operationOf("GET", "{url}/reports", """
						"request": { "header": { "X-Key": "{#global.token} {#getTickets_1.body.$.hidden4711}" } }""")));
	}

	/** The secret in the header is at a correct place, and its address is not the one of the node. */
	@Test
	void errorsOfGivesBothMistakesWhenAHeaderHasAnIncorrectReferenceAndASecretForAnotherAddress() {
		assertErrors(errorsOf(WorkflowFixture.withAnIfAndAParallel()
			.withSecretVariable("token", MAIL)
			.withNode("sendReport_1", """
					{ "type": "request", "method": "POST", "url": "https://hidden4711.example.com/reports",
					  "request": { "header": { "X-Key": "{#global.token} {#getTickets_1.body.$.hidden4711}" } } }""")),
				"sendReport_1 /draft/nodes/sendReport_1/url new-address",
				"sendReport_1 /draft/nodes/sendReport_1/request/header/X-Key invalid-reference");
	}

	/** The same expression is the condition of an IF and a value in a body. The position counts in the text of it. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			1 = 'hidden4711'                  | invalid-expression        | 2
			'1' == parseJSON('hidden4711')    | expression-function       | 7
			'a' matches '[hidden4711'         | expression-pattern        | 12
			1 == 1e10000 && 'hidden4711' == 1 | expression-outside-limits | 5
			""")
	void errorsOfGivesTheCodeAndThePositionOfTheSaveWhenAnExpressionIsIncorrect(String expression, String code,
			int position) {
		List<ReportedError> errors = errorsOf(WorkflowFixture.withAnIfAndAParallel()
			.withNode("if_1", "{ \"type\": \"if\", \"condition\": " + jsonOf(expression) + " }")
			.withRequestBody("sendReport_1", "{ \"open\": [ " + expressionOf(expression) + " ] }"));

		assertErrors(errors, "if_1 /draft/nodes/if_1/condition " + code,
				"sendReport_1 /draft/nodes/sendReport_1/request/body/open/0/$oc_expr " + code);
		assertEquals(List.of(position, position), errors.stream().map(ReportedError::position).toList());
	}

	/**
	 * The row names the reader, its reference and the code. The body of the reader has the reference as a text and in an
	 * expression. {@code skipTicket_1} and {@code closeTicket_1} read a node in the other branch.
	 */
	@ParameterizedTest(name = "{0} reads {1}")
	@CsvSource(delimiter = '|', textBlock = """
			getTickets_1  | {#sendReport_1.rs.body.$.hidden4711}    | reference-not-before
			createCI_1    | {#createCI_1.rq.body.$.hidden4711}      | reference-not-before
			skipTicket_1  | {#createCI_1.rs.body.$.hidden4711}      | reference-not-before
			closeTicket_1 | {#notify_1.rs.body.$.hidden4711}        | reference-not-before
			createCI_1    | {#hidden4711.rs.body.$.id}              | reference-unknown-node
			sendReport_1  | {#if_1.rs.body.$.hidden4711}            | invalid-reference
			sendReport_1  | {#getTickets_1.body.$.hidden4711}       | invalid-reference
			sendReport_1  | {#getTickets_1.rs.body.hidden4711}      | invalid-reference
			""")
	void errorsOfGivesTheCodeOfTheSaveWhenTheEngineCannotReadAReference(String reader, String reference, String code) {
		List<ReportedError> errors = errorsOf(WorkflowFixture.withAnIfAndAParallel()
			.withRequestBody(reader, "[ " + jsonOf(reference) + ", " + expressionOf(reference) + " ]"));

		String body = reader + " /draft/nodes/" + reader + "/request/body";
		assertErrors(errors, body + "/0 " + code, body + "/1/$oc_expr " + code);
		assertEquals(Arrays.asList(null, null), errors.stream().map(ReportedError::position).toList());
	}

	@Test
	void errorsOfGivesTheCodesOfTheSaveWhenAnOperationNodeHasIncorrectReferencesAndAnIncorrectExpression() {
		assertErrors(errorsOf(withTheConnector(aConnector(TICKETS))
			.withNode("sendReport_1", operationOf("POST", "{url}/reports", """
					"request": { "query": { "id": "{#getTickets_1.body.$.hidden4711}" },
					             "header": { "X-Team": "{#hidden4711.rs.body.$.team}" },
					             "body": { "open": { "$oc_expr": "1 = 'hidden4711'" } } }"""))),
				"sendReport_1 /draft/nodes/sendReport_1/request/query/id invalid-reference",
				"sendReport_1 /draft/nodes/sendReport_1/request/header/X-Team reference-unknown-node",
				"sendReport_1 /draft/nodes/sendReport_1/request/body/open/$oc_expr invalid-expression");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("mistakesNextToAnOperationNode")
	void errorsOfGivesTheMistakeOfTheOtherNodeWhenTheWorkflowHasAnOperationNodeToo(String description,
			WorkflowFixture workflow, String expected) {
		assertErrors(errorsOf(workflow.withConnector("tickets", aConnector(TICKETS).data())), expected);
	}

	/** Each argument: a description, the workflow, and its only error. */
	static Stream<Arguments> mistakesNextToAnOperationNode() {
		String operation = operationOf("{url}/tickets");
		return Stream.of(
				arguments("an incorrect request in a LOOP after it",
						WorkflowFixture.withALoop()
							.withNode("getTickets_1", operation)
							.withAnIncorrectMethod("createCI_1"),
						"createCI_1 /draft/nodes/createCI_1/method incorrect-value"),
				arguments("an incorrect request after the LOOP around it",
						WorkflowFixture.withALoop()
							.withNode("createCI_1", operation)
							.withAnIncorrectMethod("sendReport_1"),
						"sendReport_1 /draft/nodes/sendReport_1/method incorrect-value"),
				arguments("an incorrect request after it",
						WorkflowFixture.withAnIfAndAParallel()
							.withNode("getTickets_1", operation)
							.withAnIncorrectMethod("sendReport_1"),
						"sendReport_1 /draft/nodes/sendReport_1/method incorrect-value"),
				arguments("an incorrect request before it",
						WorkflowFixture.withAnIfAndAParallel()
							.withNode("sendReport_1", operation)
							.withAnIncorrectMethod("getTickets_1"),
						"getTickets_1 /draft/nodes/getTickets_1/method incorrect-value"));
	}

	/** In an expression, a reference without its end is an incorrect expression. */
	@Test
	void errorsOfGivesInvalidReferenceWithoutAPositionWhenAReferenceInATextHasNoEnd() {
		List<ReportedError> errors = errorsOf(WorkflowFixture.withAnIfAndAParallel()
			.withNode("sendReport_1", getOf("https://mail.example.com/hidden4711/{#getTickets_1.rs.body.$.id")));

		assertErrors(errors, "sendReport_1 /draft/nodes/sendReport_1/url invalid-reference");
		assertNull(errors.getFirst().position());
	}

	@Test
	void errorsOfGivesTheCodeOfTheSaveWhenTheConditionOfAnIfReadsALaterNode() {
		assertErrors(errorsOf(WorkflowFixture.withAnIfAndAParallel().withNode("if_1", """
				{ "type": "if", "condition": "{#sendReport_1.rs.body.$.hidden4711} == 'open'" }""")),
				"if_1 /draft/nodes/if_1/condition reference-not-before");
	}

	@Test
	void errorsOfGivesNoErrorWhenTheOtherNodesReadTheLoopCorrectly() {
		assertEquals(List.of(), errorsOf(WorkflowFixture.withALoop()));
	}

	@Test
	void errorsOfGivesNoErrorWhenALoopIsInAnotherAndOneInABranch() {
		assertEquals(List.of(), errorsOf(WorkflowFixture.withOrder(
				new Loop("loop_1", List.of(new Step("getTickets_1"), new Loop("loop_2", List.of(new Step("getCI_1"))))),
				new If("if_1", List.of(), List.of(new Loop("loop_3", List.of(new Step("getCI_2"))))))));
	}

	@Test
	void errorsOfAcceptsOnly1To50WhenALoopHasAConcurrency() {
		assertEquals(List.of(), errorsOf(aLoopWithTheConcurrency("1")));
		assertEquals(List.of(), errorsOf(aLoopWithTheConcurrency("50")));
		assertThrows(IllegalStateException.class, () -> errorsOf(aLoopWithTheConcurrency("0")));
		assertThrows(IllegalStateException.class, () -> errorsOf(aLoopWithTheConcurrency("51")));
	}

	/** A save accepts none of them. The lowest 32 bits of the large number are 2. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "-1", "4294967298", "2.5", "\"3\"", "true", "null" })
	void errorsOfThrowsWhenTheConcurrencyOfALoopIsNoWholeNumberOrOutsideItsLimits(String concurrency) {
		assertThrows(IllegalStateException.class, () -> errorsOf(aLoopWithTheConcurrency(concurrency)));
	}

	private static WorkflowFixture aLoopWithTheConcurrency(String concurrency) {
		return WorkflowFixture.withALoop()
			.withNode("loop_1", "{ \"type\": \"loop\", \"items\": \"[1, 2]\", \"concurrency\": " + concurrency + " }");
	}

	/** A save accepts the same limits, and a value outside them is a defect that must stop the run. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "operation", "request" })
	void errorsOfAcceptsOnly1To300WhenANodeWithARequestHasATimeLimit(String type) {
		assertEquals(List.of(), errorsOf(aRequestWithTheTimeLimit(type, "1")));
		assertEquals(List.of(), errorsOf(aRequestWithTheTimeLimit(type, "300")));
		assertThrows(IllegalStateException.class, () -> errorsOf(aRequestWithTheTimeLimit(type, "0")));
		assertThrows(IllegalStateException.class, () -> errorsOf(aRequestWithTheTimeLimit(type, "301")));
	}

	/** A save accepts none of them. The lowest 32 bits of the large number are 2. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "-1", "4294967298", "2.5", "\"30\"", "true", "null", "[ 30 ]" })
	void errorsOfThrowsWhenTheTimeLimitOfANodeIsNoWholeNumberOrOutsideItsLimits(String timeoutSeconds) {
		assertThrows(IllegalStateException.class,
				() -> errorsOf(aRequestWithTheTimeLimit("operation", timeoutSeconds)));
		assertThrows(IllegalStateException.class, () -> errorsOf(aRequestWithTheTimeLimit("request", timeoutSeconds)));
	}

	/** The value is correct, but no save accepts it in a node that sends no request. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			if_1       | { "type": "if", "timeoutSeconds": 30, "condition": "1 == 1" }
			loop_1     | { "type": "loop", "timeoutSeconds": 30, "items": "[1, 2]" }
			parallel_1 | { "type": "parallel", "timeoutSeconds": 30 }
			script_1   | { "type": "script", "timeoutSeconds": 30, "code": "return 5;" }
			""")
	void errorsOfThrowsWhenANodeWithoutARequestHasATimeLimit(String alias, String node) {
		WorkflowFixture workflow = WorkflowFixture
			.withOrder(new If("if_1", List.of(), List.of()), new Loop("loop_1", List.of()),
					new Parallel("parallel_1", List.of(List.of(), List.of())), new Script("script_1"))
			.withNode(alias, node);

		assertThrows(IllegalStateException.class, () -> errorsOf(workflow));
	}

	private static WorkflowFixture aRequestWithTheTimeLimit(String type, String timeoutSeconds) {
		String field = "\"timeoutSeconds\": " + timeoutSeconds;
		return withTheConnector(aConnector(TICKETS)).withNode("sendReport_1",
				type.equals("operation") ? operationOf("GET", "{url}/reports", field) : postWith(field));
	}

	/** A save accepts the same limits, and a value outside them is a defect that must stop the run. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "operation", "request" })
	void errorsOfAccepts2To10TriesAndADelayOf1To300WhenANodeWithARequestHasARetry(String type) {
		assertEquals(List.of(), errorsOf(aRequestWithTheRetry(type, retryOf("2", "1"))));
		assertEquals(List.of(), errorsOf(aRequestWithTheRetry(type, retryOf("10", "300"))));
		for (String retry : List.of(retryOf("1", "1"), retryOf("11", "1"), retryOf("2", "0"), retryOf("2", "301"))) {
			assertThrows(IllegalStateException.class, () -> errorsOf(aRequestWithTheRetry(type, retry)), retry);
		}
	}

	/** A save accepts none of them. The lowest 32 bits of the large number are 2. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"maxAttempts\": 3 }", "{ \"delaySeconds\": 5 }", "{}", "3", "null", "[ 3, 5 ]", "\"3\"",
			"{ \"maxAttempts\": 4294967298, \"delaySeconds\": 5 }", "{ \"maxAttempts\": 3, \"delaySeconds\": 4294967298 }",
			"{ \"maxAttempts\": 2.5, \"delaySeconds\": 5 }", "{ \"maxAttempts\": 3, \"delaySeconds\": 2.5 }",
			"{ \"maxAttempts\": \"3\", \"delaySeconds\": 5 }", "{ \"maxAttempts\": 3, \"delaySeconds\": null }",
			"{ \"maxAttempts\": -3, \"delaySeconds\": 5 }", "{ \"maxAttempts\": 3, \"delaySeconds\": -5 }" })
	void errorsOfThrowsWhenTheRetryOfANodeHasAValueThatNoSaveAccepts(String retry) {
		assertThrows(IllegalStateException.class, () -> errorsOf(aRequestWithTheRetry("operation", retry)));
		assertThrows(IllegalStateException.class, () -> errorsOf(aRequestWithTheRetry("request", retry)));
	}

	/** The value is correct, but no save accepts it in a node that sends no request. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			if_1       | { "type": "if", "condition": "1 == 1", "retry": { "maxAttempts": 3, "delaySeconds": 5 } }
			loop_1     | { "type": "loop", "items": "[1, 2]", "retry": { "maxAttempts": 3, "delaySeconds": 5 } }
			parallel_1 | { "type": "parallel", "retry": { "maxAttempts": 3, "delaySeconds": 5 } }
			script_1   | { "type": "script", "code": "return 5;", "retry": { "maxAttempts": 3, "delaySeconds": 5 } }
			""")
	void errorsOfThrowsWhenANodeWithoutARequestHasARetry(String alias, String node) {
		WorkflowFixture workflow = WorkflowFixture
			.withOrder(new If("if_1", List.of(), List.of()), new Loop("loop_1", List.of()),
					new Parallel("parallel_1", List.of(List.of(), List.of())), new Script("script_1"))
			.withNode(alias, node);

		assertThrows(IllegalStateException.class, () -> errorsOf(workflow));
	}

	private static String retryOf(String maxAttempts, String delaySeconds) {
		return "{ \"maxAttempts\": " + maxAttempts + ", \"delaySeconds\": " + delaySeconds + " }";
	}

	private static WorkflowFixture aRequestWithTheRetry(String type, String retry) {
		String field = "\"retry\": " + retry;
		return withTheConnector(aConnector(TICKETS)).withNode("sendReport_1",
				type.equals("operation") ? operationOf("GET", "{url}/reports", field) : postWith(field));
	}

	/** The list of the node is incorrect only together with the pages of the operation. */
	@Test
	void errorsOfGivesSplitWithPagingOnlyWhenTheOperationOfADividedNodeHasAPagination() {
		NodeConnectorFixture connector = aConnector(TICKETS).withPagination(BY_OFFSET);
		String node = operationOf("POST", "{url}/reports", """
				SPLIT "request": { "query": { "startAt": 0 },
				                   "body": { "tickets": "{#getTickets_1.rs.body.$.tickets}" } }""");
		String divided = node.replace("SPLIT", "\"split\": { \"list\": \"$.tickets\", \"maxItems\": 100 },");

		assertErrors(errorsOf(withTheConnector(connector).withOperation("sendReport_1", connector.operation())
			.withNode("sendReport_1", node.replace("SPLIT", ""))));
		assertErrors(errorsOf(withTheConnector(connector).withNode("sendReport_1", divided)));
		assertErrors(
				errorsOf(withTheConnector(connector).withOperation("sendReport_1", connector.operation())
					.withNode("sendReport_1", divided)),
				"sendReport_1 /draft/nodes/sendReport_1/split split-with-paging");
	}

	/** A save accepts the same values, and another one is a defect that must stop the run. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "operation", "request" })
	void errorsOfAccepts1To100000ElementsAndEachWhenEmptyWhenANodeWithARequestHasASplit(String type) {
		for (String split : List.of(splitOf("\"maxItems\": 1"), splitOf("\"maxItems\": 100000"),
				splitOf("\"whenEmpty\": \"skip\""), splitOf("\"whenEmpty\": \"send\""), "{ \"list\": \"$.tickets\" }",
				"{ \"list\": \"$\" }", "{ \"list\": \"$.team.tickets\" }")) {
			assertEquals(List.of(), errorsOf(aRequestWithTheSplit(type, split)), split);
		}
		for (String split : List.of(splitOf("\"maxItems\": 0"), splitOf("\"maxItems\": 100001"))) {
			assertThrows(IllegalStateException.class, () -> errorsOf(aRequestWithTheSplit(type, split)), split);
		}
	}

	/** The lowest 32 bits of the large number are 1000. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "operation", "request" })
	void errorsOfAcceptsOnlyTheMaxBytesAndTheOnErrorOfASaveWhenANodeWithARequestHasASplit(String type) {
		for (String field : List.of("\"maxBytes\": 1000", "\"maxBytes\": 100000000", "\"onError\": \"stop\"",
				"\"onError\": \"continue\"", "\"maxItems\": 1, \"maxBytes\": 1000, \"onError\": \"stop\"")) {
			assertEquals(List.of(), errorsOf(aRequestWithTheSplit(type, splitOf(field))), field);
		}
		for (String field : List.of("\"maxBytes\": 999", "\"maxBytes\": 100000001", "\"maxBytes\": 4294968296",
				"\"maxBytes\": -1000", "\"maxBytes\": 1000.5", "\"maxBytes\": \"1000\"", "\"maxBytes\": null",
				"\"onError\": \"Continue\"", "\"onError\": \"skip\"", "\"onError\": true", "\"onError\": null")) {
			assertThrows(IllegalStateException.class, () -> errorsOf(aRequestWithTheSplit(type, splitOf(field))), field);
		}
	}

	/** A save accepts none of them. The lowest 32 bits of the large number are 100. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{}", "{ \"maxItems\": 100 }", "100", "null", "[ \"$.tickets\" ]", "\"$.tickets\"",
			"{ \"list\": null }", "{ \"list\": 5 }", "{ \"list\": \"tickets\" }", "{ \"list\": \"$.tickets[*]\" }",
			"{ \"list\": \"$..tickets\" }", "{ \"list\": \"$.other\" }", "{ \"list\": \"$.tickets.items\" }",
			"{ \"list\": \"$.tickets\", \"maxItems\": 4294967396 }", "{ \"list\": \"$.tickets\", \"maxItems\": 2.5 }",
			"{ \"list\": \"$.tickets\", \"maxItems\": \"100\" }", "{ \"list\": \"$.tickets\", \"maxItems\": null }",
			"{ \"list\": \"$.tickets\", \"maxItems\": -100 }", "{ \"list\": \"$.tickets\", \"whenEmpty\": \"Send\" }",
			"{ \"list\": \"$.tickets\", \"whenEmpty\": null }", "{ \"list\": \"$.tickets\", \"whenEmpty\": true }",
			"{ \"list\": \"$.tickets\", \"size\": 100 }" })
	void errorsOfThrowsWhenTheSplitOfANodeHasAValueThatNoSaveAccepts(String split) {
		assertThrows(IllegalStateException.class, () -> errorsOf(aRequestWithTheSplit("operation", split)));
		assertThrows(IllegalStateException.class, () -> errorsOf(aRequestWithTheSplit("request", split)));
	}

	/** The {@code split} is correct, but no save accepts it together with the other fields. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"request\": { \"body\": { \"tickets\": [] } }",
			"\"request\": { \"body\": { \"tickets\": [ 1, 2 ] } }",
			"\"contentType\": \"text/plain\", "
					+ "\"request\": { \"body\": { \"tickets\": \"{#getTickets_1.rs.body.$.tickets}\" } }" })
	void errorsOfThrowsWhenADividedNodeHasAnArrayWithoutExactly1EntryOrAnotherFormatThanJson(String fields) {
		String divided = "\"split\": " + splitOf("\"maxItems\": 100") + ", " + fields;

		assertThrows(IllegalStateException.class, () -> errorsOf(aPostWith("operation", divided)));
		assertThrows(IllegalStateException.class, () -> errorsOf(aPostWith("request", divided)));
	}

	/** The value is correct, but no save accepts it in a node that sends no request. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			if_1       | { "type": "if", "condition": "1 == 1", "split": { "list": "$.tickets" } }
			loop_1     | { "type": "loop", "items": "[1, 2]", "split": { "list": "$.tickets" } }
			parallel_1 | { "type": "parallel", "split": { "list": "$.tickets" } }
			script_1   | { "type": "script", "code": "return 5;", "split": { "list": "$.tickets" } }
			""")
	void errorsOfThrowsWhenANodeWithoutARequestHasASplit(String alias, String node) {
		WorkflowFixture workflow = WorkflowFixture
			.withOrder(new If("if_1", List.of(), List.of()), new Loop("loop_1", List.of()),
					new Parallel("parallel_1", List.of(List.of(), List.of())), new Script("script_1"))
			.withNode(alias, node);

		assertThrows(IllegalStateException.class, () -> errorsOf(workflow));
	}

	/** The reference is correct for a node with 1 request. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#createTickets_1.rs.body.$.id}", "{#createTickets_1.rq.body.$.tickets}",
			"{#createTickets_1.rs.status?}" })
	void errorsOfGivesRoundSelectorCountOnlyForADividedNodeWhenALaterNodeReadsItWithoutARequestSelector(
			String reference) {
		String request = "\"request\": { \"body\": { \"tickets\": \"{#getTickets_1.rs.body.$.tickets}\" } }";
		WorkflowFixture workflow = WorkflowFixture
			.withOrder(new Step("getTickets_1"), new Step("createTickets_1"), new Step("sendReport_1"))
			.withRequestBody("sendReport_1", jsonOf(reference));

		assertErrors(errorsOf(workflow.withNode("createTickets_1", postWith(request))));
		assertErrors(
				errorsOf(workflow.withNode("createTickets_1",
						postWith("\"split\": " + splitOf("\"maxItems\": 100") + ", " + request))),
				"sendReport_1 /draft/nodes/sendReport_1/request/body round-selector-count");
	}

	@Test
	void errorsOfGivesNoErrorWhenALaterNodeReadsFailedOfADividedNodeWithoutARequestSelector() {
		WorkflowFixture workflow = WorkflowFixture
			.withOrder(new Step("getTickets_1"), new Step("createTickets_1"), new Step("sendReport_1"))
			.withRequestBody("sendReport_1", jsonOf("{#createTickets_1.failed}"))
			.withNode("createTickets_1", postWith("\"split\": " + splitOf("\"maxItems\": 100")
					+ ", \"request\": { \"body\": { \"tickets\": \"{#getTickets_1.rs.body.$.tickets}\" } }"));

		assertErrors(errorsOf(workflow));
	}

	/** Without 1 source list, a run would not know how many elements the list has. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "operation", "request" })
	void errorsOfAcceptsAnElementFormOnlyWhenItsReferencesHave1SourceList(String type) {
		String id = "{#getTickets_1.rs.body.$.tickets[*].id}";
		String title = "{#getTickets_1.rs.body.$.tickets[*].title?}";
		for (String entry : List.of("\"" + id + "\"", "{ \"id\": \"" + id + "\", \"title\": \"" + title + "\" }",
				"{ \"id\": \"" + id + "\", \"team\": \"{#getTickets_1.rs.body.$.team}\", \"kind\": \"incident\" }",
				"{ \"text\": { \"$oc_expr\": \"concat(" + id + ", " + title + ")\" } }")) {
			assertErrors(errorsOf(aPostWith(type, withTheEntry(entry))));
		}
		String script = "{ \"$oc_script\": { \"code\": \"return id;\", \"inputs\": { \"id\": \"" + id + "\" } } }";
		assertErrors(errorsOf(aPostWith(type, withTheEntry(script))), SCRIPT_NOT_SUPPORTED);
		for (String entry : List.of("{ \"id\": \"" + id + "\", \"user\": \"{#getTickets_1.rs.body.$.users[*].id}\" }",
				"{ \"id\": \"{#getTickets_1.rs.body.$.id}\" }", "{ \"kind\": \"incident\" }")) {
			assertThrows(IllegalStateException.class, () -> errorsOf(aPostWith(type, withTheEntry(entry))), entry);
		}
	}

	private static String withTheEntry(String entry) {
		return "\"split\": " + splitOf("\"maxItems\": 100") + ", \"request\": { \"body\": { \"tickets\": [ " + entry
				+ " ] } }";
	}

	private static String splitOf(String field) {
		return "{ \"list\": \"$.tickets\", " + field + " }";
	}

	private static WorkflowFixture aRequestWithTheSplit(String type, String split) {
		String list = "\"{#getTickets_1.rs.body.$.tickets}\"";
		String fields = "\"split\": " + split + ", \"request\": { \"body\": "
				+ (split.contains("\"$\"") ? list : "{ \"tickets\": " + list + ", \"team\": { \"tickets\": " + list + " } }")
				+ " }";
		return aPostWith(type, fields);
	}

	private static WorkflowFixture aPostWith(String type, String fields) {
		return withTheConnector(aConnector(TICKETS)).withNode("sendReport_1",
				type.equals("operation") ? operationOf("POST", "{url}/reports", fields) : postWith(fields));
	}

	/** The number of the rounds would show a part of the secret. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', value = { "{#global.token} | 0", "[1, {#global.token}] | 4" })
	void errorsOfGivesSecretPlaceWhenASecretGlobalVariableIsInTheItemsOfALoop(String items, int position) {
		List<ReportedError> errors = errorsOf(WorkflowFixture.withALoop()
			.withSecretVariable("token", MAIL)
			.withNode("loop_1", "{ \"type\": \"loop\", \"items\": \"" + items + "\" }"));

		assertErrors(errors, "loop_1 /draft/nodes/loop_1/items secret-place");
		assertEquals(position, errors.getFirst().position());
	}

	@ParameterizedTest(name = "{0} reads {1}")
	@CsvSource(delimiter = '|', textBlock = """
			sendReport_1 | {#loop_1.item.$.hidden4711}             | reference-outside-loop
			sendReport_1 | {#createCI_1.rs.body.$.hidden4711}      | round-selector-count
			createCI_1   | {#hidden4711.item.$.id}                 | reference-unknown-node
			""")
	void errorsOfGivesOnlyTheErrorOfTheReferenceWhenAReferenceToALoopIsIncorrect(String reader, String reference,
			String code) {
		assertErrors(errorsOf(WorkflowFixture.withALoop().withRequestBody(reader, jsonOf(reference))),
				reader + " /draft/nodes/" + reader + "/request/body " + code);
	}

	@Test
	void errorsOfGivesOnlyTheErrorOfTheItemsWhenTheItemsAreAnIncorrectExpression() {
		assertErrors(errorsOf(WorkflowFixture.withALoop().withNode("loop_1", """
				{ "type": "loop", "items": "['hidden4711'" }""")),
				"loop_1 /draft/nodes/loop_1/items invalid-expression");
	}

	/** A run executes only 1 list of an IF, and a LOOP with an empty list executes no node. */
	@Test
	void errorsOfGivesEachMistakeWhenEachPlaceOfTheOrderHasOne() {
		WorkflowFixture workflow = WorkflowFixture.withOrder(new Step("getTickets_1"),
				new If("if_1", List.of(new Step("createCI_1")), List.of(new Step("skipTicket_1"))),
				new Parallel("parallel_1", List.of(List.of(new Step("notify_1")), List.of(new Step("closeTicket_1")))),
				new Loop("loop_1", List.of(new Step("tagCI_1"))), new Step("sendReport_1"));
		List<String> requests = List.of("getTickets_1", "createCI_1", "skipTicket_1", "notify_1", "closeTicket_1",
				"tagCI_1", "sendReport_1");
		requests.forEach(workflow::withAnIncorrectMethod);

		assertErrors(errorsOf(workflow),
				requests.stream()
					.map(alias -> alias + " /draft/nodes/" + alias + "/method incorrect-value")
					.toArray(String[]::new));
	}

	/** The incorrect reference does not hide the incorrect method, and the other way round. */
	@Test
	void errorsOfGivesEachMistakeOfANodeWhenItHasAnIncorrectFieldAReferenceAndAnExpression() {
		assertErrors(errorsOf(WorkflowFixture.withAnIfAndAParallel().withNode("sendReport_1", """
				{ "type": "request", "method": "TRACE", "url": "https://mail.example.com/reports",
				  "request": { "query": { "id": "{#getTickets_1.body.$.hidden4711}" },
				               "header": { "X-Team": { "$oc_expr": "1 = 'hidden4711'" } } } }""")),
				"sendReport_1 /draft/nodes/sendReport_1/method incorrect-value",
				"sendReport_1 /draft/nodes/sendReport_1/request/query/id invalid-reference",
				"sendReport_1 /draft/nodes/sendReport_1/request/header/X-Team/$oc_expr invalid-expression");
	}

	/** The {@code :name} parts of the URL stay known, so the incorrect path parameter has its error too. */
	@Test
	void errorsOfGivesTheErrorOfThePathParameterWhenAReferenceInTheUrlIsIncorrect() {
		assertErrors(errorsOf(WorkflowFixture.withAnIfAndAParallel().withNode("sendReport_1", """
				{ "type": "request", "method": "GET",
				  "url": "https://mail.example.com/:team/{#getTickets_1.body.$.hidden4711}/:id",
				  "request": { "path": { "team": "blue", "id": ".." } } }""")),
				"sendReport_1 /draft/nodes/sendReport_1/url invalid-reference",
				"sendReport_1 /draft/nodes/sendReport_1/request/path/id incorrect-value");
	}

	/** The script is the only mistake of the workflow. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("workflowsWithAScript")
	void errorsOfGivesOnlyScriptNotSupportedWhenAScriptIsAtAPermittedPlace(String place, WorkflowFixture workflow) {
		assertErrors(errorsOf(workflow), SCRIPT_NOT_SUPPORTED);
	}

	/** Each argument: the place of the script, and the workflow. */
	static Stream<Arguments> workflowsWithAScript() {
		return Stream.of(
				arguments("a script node",
						WorkflowFixture.withOrder(new Step("getTickets_1"), new Script("script_1"))
							.withNode("script_1", """
									{ "type": "script", "code": "return '{#hidden4711' + id;",
									  "inputs": { "id": "{#getTickets_1.rs.body.$.id}" } }""")),
				arguments("a script node in a branch of a Parallel in an IF", WorkflowFixture.withOrder(new If("if_1",
						List.of(new Parallel("parallel_1", List.of(List.of(new Step("notify_1")), List.of(new Script("script_1"))))),
						List.of()))),
				withALastNode("a path parameter", """
						{ "type": "request", "method": "GET", "url": "https://mail.example.com/reports/:id",
						  "request": { "path": { "id": SCRIPT } } }"""),
				withALastNode("a query parameter", postWith("\"request\": { \"query\": { \"team\": SCRIPT } }")),
				withALastNode("a header", postWith("\"request\": { \"header\": { \"X-Team\": SCRIPT } }")),
				withALastNode("the full body", postWith("\"request\": { \"body\": SCRIPT }")),
				withALastNode("a value in the lists and objects of a body",
						postWith("\"request\": { \"body\": { \"open\": [ 1, [ { \"id\": SCRIPT } ] ] } }")),
				withALastNode("a field of a form", postWith("""
						"contentType": "application/x-www-form-urlencoded", "request": { "body": { "team": SCRIPT } }""")),
				withALastNode("the full url", "{ \"type\": \"request\", \"method\": \"GET\", \"url\": SCRIPT }"),
				withALastNode("a header of an operation node",
						NodeFixture.operationOf("GET", "{url}/reports", "\"request\": { \"header\": { \"X-Team\": SCRIPT } }")),
				withALastNode("an element of a list in a query parameter",
						postWith("\"request\": { \"query\": { \"tag\": [ \"a\", SCRIPT ] } }")),
				arguments("the full condition", WorkflowFixture.withAnIfAndAParallel()
					.withNode("if_1", "{ \"type\": \"if\", \"condition\": " + SCRIPT + " }")));
	}

	/** @param node the JSON object of the last node of the workflow, with the word SCRIPT in place of the script */
	private static Arguments withALastNode(String place, String node) {
		return arguments(place,
				withTheConnector(aConnector(TICKETS)).withNode("sendReport_1", node.replace("SCRIPT", SCRIPT)));
	}

	/** A path parameter permits no list, and a header permits no object. This mistake does not hide the script in it. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldsOfAnotherTypeWithAScript")
	void errorsOfGivesWrongTypeAndScriptNotSupportedWhenAScriptIsInAValueThatItsFieldDoesNotPermit(String field,
			String node) {
		assertErrors(
				errorsOf(withTheConnector(aConnector(TICKETS)).withNode("sendReport_1", node.replace("SCRIPT", SCRIPT))),
				"sendReport_1 /draft/nodes/sendReport_1/request/" + field + " wrong-type", SCRIPT_NOT_SUPPORTED);
	}

	/** Each argument: the path of the field in the request, and the node, with the word SCRIPT in place of the script. */
	static Stream<Arguments> fieldsOfAnotherTypeWithAScript() {
		return Stream.of(
				arguments("path/id",
						operationOf("GET", "{url}/reports/:id", "\"request\": { \"path\": { \"id\": [ SCRIPT ] } }")),
				arguments("header/X-Team", operationOf("GET", "{url}/reports",
						"\"request\": { \"header\": { \"X-Team\": { \"a\": SCRIPT } } }")));
	}

	/** A run executes only 1 list of the IF, so it possibly does not reach the script. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "getTickets_1", "createCI_1", "skipTicket_1", "notify_1", "closeTicket_1", "sendReport_1" })
	void errorsOfGivesOnlyScriptNotSupportedWhenOneNodeOfTheOrderHasAScript(String alias) {
		assertErrors(errorsOf(WorkflowFixture.withAnIfAndAParallel().withRequestBody(alias, "[ " + SMALL_SCRIPT + " ]")),
				SCRIPT_NOT_SUPPORTED);
	}

	@Test
	void errorsOfGivesOnlyScriptNotSupportedWhenAScriptIsInTheLoopOrGivesItsItems() {
		assertErrors(errorsOf(WorkflowFixture.withALoop().withRequestBody("createCI_1", SCRIPT)),
				SCRIPT_NOT_SUPPORTED);
		assertErrors(errorsOf(WorkflowFixture.withALoop()
			.withNode("loop_1", "{ \"type\": \"loop\", \"items\": " + SCRIPT + " }")), SCRIPT_NOT_SUPPORTED);
	}

	@Test
	void errorsOfGivesScriptNotSupportedOneTimeWhenTheWorkflowHasManyScripts() {
		assertErrors(
				errorsOf(WorkflowFixture
					.withOrder(new Step("getTickets_1"), new Script("script_1"), new If("if_1", List.of(), List.of()),
							new Script("script_2"), new Step("sendReport_1"))
					.withNode("if_1", "{ \"type\": \"if\", \"condition\": " + SCRIPT + " }")
					.withRequestBody("sendReport_1", "[ " + SCRIPT + ", " + SMALL_SCRIPT + " ]")),
				SCRIPT_NOT_SUPPORTED);
	}

	/** The 2 bodies have the same characters: 1 time as an object, and 1 time in a text. */
	@Test
	void errorsOfGivesScriptNotSupportedOnlyForTheObjectWhenATextHasTheSameCharacters() {
		WorkflowFixture withAnObject = WorkflowFixture.withAnIfAndAParallel()
			.withRequestBody("sendReport_1", "[ " + SMALL_SCRIPT + ", \"$oc_script\" ]");
		WorkflowFixture withATextOnly = WorkflowFixture.withAnIfAndAParallel()
			.withRequestBody("sendReport_1", "[ " + jsonOf(SMALL_SCRIPT) + ", \"$oc_script\" ]");

		assertAll(() -> assertErrors(errorsOf(withAnObject), SCRIPT_NOT_SUPPORTED),
				() -> assertErrors(errorsOf(withATextOnly)));
	}

	/** The engine replaces no reference in the code of a script, so the code has no mistake here. */
	@Test
	void errorsOfGivesTheCodesOfTheSaveAndScriptNotSupportedWhenTheInputsOfAScriptNodeAreIncorrect() {
		assertErrors(errorsOf(WorkflowFixture.withOrder(new Step("getTickets_1"), new Script("script_1"))
			.withNode("script_1", """
					{ "type": "script", "code": "return '{#hidden4711';",
					  "inputs": { "id": "{#getTickets_1.rs.body.$.id}", "team": "{#hidden4711.rs.body.$.team}",
					              "open": [ { "$oc_expr": "1 = 'hidden4711'" } ] } }""")),
				"script_1 /draft/nodes/script_1/inputs/team reference-unknown-node",
				"script_1 /draft/nodes/script_1/inputs/open/0/$oc_expr invalid-expression", SCRIPT_NOT_SUPPORTED);
	}

	/** Each path is the one of the same mistake at the save. */
	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("fieldsWithAScript")
	void errorsOfGivesTheCodesOfTheSaveAndScriptNotSupportedWhenTheInputsOfAScriptInAFieldAreIncorrect(String alias,
			String field, String node) {
		String script = """
				{ "$oc_script": { "code": "return '{#hidden4711';",
				                  "inputs": { "team": "{#hidden4711.rs.body.$.team}",
				                              "open": [ { "$oc_expr": "1 = 'hidden4711'" } ] } } }""";

		String inputs = alias + " /draft/nodes/" + alias + field + "/$oc_script/inputs";
		assertErrors(errorsOf(WorkflowFixture.withAnIfAndAParallel().withNode(alias, node.replace("SCRIPT", script))),
				inputs + "/team reference-unknown-node", inputs + "/open/0/$oc_expr invalid-expression",
				SCRIPT_NOT_SUPPORTED);
	}

	/** Each argument: the alias, the path of the field in the node, and the node with the word SCRIPT in the field. */
	static Stream<Arguments> fieldsWithAScript() {
		return Stream.of(
				arguments("sendReport_1", "/url", "{ \"type\": \"request\", \"method\": \"GET\", \"url\": SCRIPT }"),
				arguments("sendReport_1", "/request/body/open/0",
						postWith("\"request\": { \"body\": { \"open\": [ SCRIPT ] } }")),
				arguments("if_1", "/condition", "{ \"type\": \"if\", \"condition\": SCRIPT }"));
	}

	/** Only the script needs a value of the run. The method and the header are incorrect without one. */
	@Test
	void errorsOfGivesTheErrorsOfTheOtherFieldsTooWhenTheUrlOfTheNodeIsAScript() {
		assertErrors(errorsOf(WorkflowFixture.withAnIfAndAParallel().withNode("sendReport_1", """
				{ "type": "request", "method": "TRACE", "url": SCRIPT,
				  "request": { "header": { "X-Team": "hidden4711\\r\\nX-Admin: 1" } } }""".replace("SCRIPT", SCRIPT))),
				"sendReport_1 /draft/nodes/sendReport_1/method incorrect-value",
				"sendReport_1 /draft/nodes/sendReport_1/request/header/X-Team incorrect-value", SCRIPT_NOT_SUPPORTED);
	}

	/** The script is in the last node, after 100 nodes with 1 mistake. The run record must still show this reason. */
	@Test
	void errorsOfGivesScriptNotSupportedInThe100ErrorsWhenTheWorkflowHas100OtherMistakes() {
		List<ReportedError> errors = errorsOf(
				WorkflowFixture.withIncorrectRequests(101).withRequestBody("request_100", SMALL_SCRIPT));

		assertEquals(100, errors.size());
		assertEquals(1, errors.stream().filter(error -> error.code().equals("script-not-supported")).count(),
				"the errors with script-not-supported");
		assertEquals("script-not-supported", errors.getFirst().code(), "the first error");
	}

	/** Without this, some long names could make the errors too large for 1 run record. */
	@Test
	void errorsOfGivesThePathOfTheNodeWhenThePathOfTheIncorrectFieldIsVeryLong() {
		String name = "n".repeat(6_000);

		List<ReportedError> errors = errorsOf(WorkflowFixture.withAnIfAndAParallel()
			.withRequestBody("sendReport_1", "{ \"" + name + "\": { \"$oc_expr\": \"1 = 'hidden4711'\" } }"));

		assertErrors(errors, "sendReport_1 /draft/nodes/sendReport_1 invalid-expression");
		assertNull(errors.getFirst().position());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("workflowsWithMoreThan100Mistakes")
	void errorsOfGives100ErrorsWhenTheWorkflowHasMoreThan100Mistakes(String description, WorkflowFixture workflow) {
		assertEquals(100, errorsOf(workflow).size());
	}

	/** Each argument: a description and the workflow. No node alone has more than 100 mistakes. */
	static Stream<Arguments> workflowsWithMoreThan100Mistakes() {
		String query = IntStream.range(0, 60).mapToObj(i -> "\"q" + i + "\": {}").collect(Collectors.joining(", "));
		String with60Mistakes = postWith("\"request\": { \"query\": { " + query + " } }");
		return Stream.of(arguments("101 nodes with 1 mistake", WorkflowFixture.withIncorrectRequests(101)),
				arguments("2 nodes with 60 mistakes",
						WorkflowFixture.withOrder(new Step("getTickets_1"), new Step("sendReport_1"))
							.withNode("getTickets_1", with60Mistakes)
							.withNode("sendReport_1", with60Mistakes)));
	}

	/** @return the correct workflow with an IF and a Parallel, in a run with the connector {@code tickets} */
	private static WorkflowFixture withTheConnector(NodeConnectorFixture connector) {
		return WorkflowFixture.withAnIfAndAParallel().withConnector("tickets", connector.data());
	}

	private static String expressionOf(String text) {
		return "{ \"$oc_expr\": " + jsonOf(text) + " }";
	}

	private List<ReportedError> errorsOf(WorkflowFixture workflow) {
		JobMessage message = workflow.jobMessage();
		return preparation.errorsOf(message, preparation.scriptsOf(message, new RunStop()), AN_HOUR_BEFORE).orElseThrow();
	}

}
