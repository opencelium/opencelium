package io.opencelium.execution.engine.intake;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.getOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The preparation examines the full workflow of a run and gives all its mistakes together, 100 or less:
 * <ul>
 * <li>a field that needs no value of the run and is incorrect, with the code that the request of a node gives</li>
 * <li>an expression or a reference that the engine cannot read, with the code of the same mistake at the save of a
 * workflow</li>
 * <li>each LOOP node, with {@code loop-not-supported} and the path of the node</li>
 * </ul>
 * It also examines a node that the run possibly does not reach. An {@code operation} node gives the errors of its
 * references and its expressions, and it hides no mistake of another node.
 * <p>
 * An error has the alias of its node, the JSON Pointer of the part, a code and a message. Only an error of an expression
 * itself has a position in the text of the expression. An error of a reference in an expression has none, the same as at a
 * save. No error shows a value of the workflow. The values with a mistake have the text {@code hidden4711}, and each
 * comparison looks for it.
 */
class RunPreparationTest {

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final RunPreparation preparation = new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS));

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

	/** The engine examines these texts without the data of the connector. */
	@Test
	void errorsOfGivesTheCodesOfTheSaveWhenAnOperationNodeHasIncorrectReferencesAndAnIncorrectExpression() {
		assertErrors(errorsOf(WorkflowFixture.withAnIfAndAParallel()
			.withNode("sendReport_1", NodeFixture.operationOf("POST", "{url}/reports", """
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
		assertErrors(errorsOf(workflow), expected);
	}

	/** Each argument: a description, the workflow, and its only error. */
	static Stream<Arguments> mistakesNextToAnOperationNode() {
		String operation = NodeFixture.operationOf("{url}/tickets");
		return Stream.of(
				arguments("a LOOP after it", WorkflowFixture.withALoop().withNode("getTickets_1", operation),
						"loop_1 /draft/nodes/loop_1 loop-not-supported"),
				arguments("a LOOP around it", WorkflowFixture.withALoop().withNode("createCI_1", operation),
						"loop_1 /draft/nodes/loop_1 loop-not-supported"),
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

	/** The nodes in the LOOP and after it are correct, so the LOOP is the only mistake. */
	@Test
	void errorsOfGivesOnlyLoopNotSupportedWhenTheOtherNodesReadTheLoopCorrectly() {
		assertErrors(errorsOf(WorkflowFixture.withALoop()), "loop_1 /draft/nodes/loop_1 loop-not-supported");
	}

	@Test
	void errorsOfGivesLoopNotSupportedForEachLoopWhenOneIsInAnotherAndOneInABranch() {
		assertErrors(
				errorsOf(WorkflowFixture.withOrder(
						new Loop("loop_1", List.of(new Step("getTickets_1"), new Loop("loop_2", List.of(new Step("getCI_1"))))),
						new If("if_1", List.of(), List.of(new Loop("loop_3", List.of(new Step("getCI_2"))))))),
				"loop_1 /draft/nodes/loop_1 loop-not-supported",
				"loop_2 /draft/nodes/loop_2 loop-not-supported",
				"loop_3 /draft/nodes/loop_3 loop-not-supported");
	}

	@ParameterizedTest(name = "{0} reads {1}")
	@CsvSource(delimiter = '|', textBlock = """
			sendReport_1 | {#loop_1.item.$.hidden4711}             | reference-outside-loop
			sendReport_1 | {#createCI_1.rs.body.$.hidden4711}      | round-selector-count
			createCI_1   | {#hidden4711.item.$.id}                 | reference-unknown-node
			""")
	void errorsOfGivesTheErrorOfTheReferenceAndOfTheLoopWhenAReferenceToALoopIsIncorrect(String reader,
			String reference, String code) {
		assertErrors(errorsOf(WorkflowFixture.withALoop().withRequestBody(reader, jsonOf(reference))),
				"loop_1 /draft/nodes/loop_1 loop-not-supported", reader + " /draft/nodes/" + reader + "/request/body " + code);
	}

	@Test
	void errorsOfGivesTheErrorOfTheItemsAndOfTheLoopWhenTheItemsAreAnIncorrectExpression() {
		assertErrors(errorsOf(WorkflowFixture.withALoop().withNode("loop_1", """
				{ "type": "loop", "items": "['hidden4711'" }""")),
				"loop_1 /draft/nodes/loop_1 loop-not-supported", "loop_1 /draft/nodes/loop_1/items invalid-expression");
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
				Stream.concat(Stream.of("loop_1 /draft/nodes/loop_1 loop-not-supported"),
						requests.stream().map(alias -> alias + " /draft/nodes/" + alias + "/method incorrect-value"))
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

	/** The engine replaces no reference in the code of a script, so the code has no mistake here. */
	@Test
	void errorsOfGivesTheCodesOfTheSaveWhenTheInputsOfAScriptAreIncorrect() {
		assertErrors(errorsOf(WorkflowFixture.withOrder(new Step("getTickets_1"), new Script("script_1"))
			.withNode("script_1", """
					{ "type": "script", "code": "return '{#hidden4711';",
					  "inputs": { "id": "{#getTickets_1.rs.body.$.id}", "team": "{#hidden4711.rs.body.$.team}",
					              "open": [ { "$oc_expr": "1 = 'hidden4711'" } ] } }""")),
				"script_1 /draft/nodes/script_1/inputs/team reference-unknown-node",
				"script_1 /draft/nodes/script_1/inputs/open/0/$oc_expr invalid-expression");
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

	private static String expressionOf(String text) {
		return "{ \"$oc_expr\": " + jsonOf(text) + " }";
	}

	private List<ReportedError> errorsOf(WorkflowFixture workflow) {
		return preparation.errorsOf(workflow.jobMessage());
	}

}
