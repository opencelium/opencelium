package io.opencelium.core.workflow.rules;

import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rules of the references of a workflow. The examination reads each text of a node that can hold references: the
 * URL, the condition of an IF, the items of a LOOP, and each text of a request at each depth, also an expression. The
 * name of a node holds no reference. An incorrect reference gives an error with the alias of the reader, the JSON
 * Pointer of the text and 1 of these codes:
 * <ul>
 * <li>{@code invalid-reference}: a wrong form, or the request or the response of an IF, a LOOP or a Parallel;</li>
 * <li>{@code reference-unknown-node}: no node has the alias;</li>
 * <li>{@code reference-not-before}: the node is not before the reader, or it is in another branch;</li>
 * <li>{@code reference-outside-loop}: the reader is not in the LOOP of the element, of the number or of an index;</li>
 * <li>{@code round-selector-count}: not 1 round selector for each LOOP that is around the node only.</li>
 * </ul>
 * An incorrect part of the workflow hides no error of a reference in another part, and it gives no second error at the
 * reference. The examination of a text stops at a reference with a wrong form.
 * <p>
 * The references of a workflow have 1,000 filter conditions or less together. The first text over the limit gets
 * {@code outside-limits}, and the examination of the references stops there.
 * <p>
 * Most tests start with the correct workflow of {@link WorkflowFixture#withEachBlock()} and add references, so that the
 * workflow has exactly the errors of these references.
 */
class ReferenceRulesTest {

	/** The JSON text of a reference to a node that no test workflow has. */
	private static final String UNKNOWN = "\"{#createCI_9.rs.body.$.id}\"";

	/** The row names the reader, its reference and the code. The body of the request of the reader is the reference. */
	@ParameterizedTest(name = "{0} reads {1}")
	@CsvSource(delimiter = '|', textBlock = """
			getTickets_1  | {#sendReport_1.rs.body.$.id}                              | reference-not-before
			getTickets_1  | {#createCI_1[*].rs.body.$.id}                             | reference-not-before
			getTickets_1  | {#createCI_1.rs.body.$.id}                                | reference-not-before
			createCI_1    | {#createCI_1.rq.body.$.id}                                | reference-not-before
			skipTicket_1  | {#createCI_1.rs.body.$.id}                                | reference-not-before
			closeTicket_1 | {#notify_1.rs.status}                                     | reference-not-before
			createCI_1    | {#getTickets_9.rs.body.$.id}                              | reference-unknown-node
			createCI_1    | {#gettickets_1.rs.body.$.id}                              | reference-unknown-node
			createCI_1    | {#loop_9.item.$.id}                                       | reference-unknown-node
			sendReport_1  | {#createCI_1[{#loop_9.index}].rs.body.$.id}               | reference-unknown-node
			sendReport_1  | {#loop_1.item.$.id}                                       | reference-outside-loop
			getTickets_1  | {#loop_1.index}                                           | reference-outside-loop
			sendReport_1  | {#getTickets_1.rs.body.$.result[{#loop_1.index}].id}      | reference-outside-loop
			sendReport_1  | {#createCI_1.rs.body.$.id}                                | round-selector-count
			sendReport_1  | {#createCI_1[*][*].rs.body.$.id}                          | round-selector-count
			closeTicket_1 | {#createCI_1[*].rs.body.$.id}                             | round-selector-count
			createCI_1    | {#getTickets_1.body.$.id}                                 | invalid-reference
			createCI_1    | {#getTickets_1.rs.body.$.a b}                             | invalid-reference
			createCI_1    | {#getTickets_1.rs.body.$.id                               | invalid-reference
			createCI_1    | {#webhook.path.$.id}                                      | invalid-reference
			closeTicket_1 | {#if_1.rs.body.$.id}                                      | invalid-reference
			""")
	void examineGivesTheCodeOfTheRuleWhenAReferenceIsIncorrect(String reader, String reference, String code) {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, reader, "\"" + reference + "\"");

		assertThat(errorsOf(workflow))
			.containsExactly(new Found(reader, "/draft/nodes/" + reader + "/request/body", code));
	}

	/** Each text of the list but the last one is correct for a node after the LOOP. */
	@Test
	void examineGivesOnlyTheErrorOfTheIncorrectReferenceWhenARequestAfterALoopHasCorrectReferencesToo() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "sendReport_1", """
				[ "{#getTickets_1.rs.status}", "{#getTickets_1.rs.header.$.Date}", "{#getTickets_1.rq.query.$.state}",
				  "{#createCI_1[*].rs.body.$.id}", "{#createCI_1[-1].rs.body.$.id?}", "{#notify_1[0].rq.body.$.text}",
				  "{#webhook.query.$.id} of {#global.limit}", "{#global.limit.$.max?}", "{##createCI_9.rs.body.$.id}",
				  "{token}", "{#createCI_1[*].rs.body.$.id} and {#createCI_1.rs.body.$.id}" ]
				""");

		assertThat(errorsOf(workflow)).containsExactly(
				new Found("sendReport_1", "/draft/nodes/sendReport_1/request/body/10", "round-selector-count"));
	}

	/** Each text of the list but the last one is correct for a node in the LOOP and after the IF. */
	@Test
	void examineGivesOnlyTheErrorOfTheIncorrectReferenceWhenARequestInALoopHasCorrectReferencesToo() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "closeTicket_1", """
				[ "{#loop_1.item.$.id}", "Round {#loop_1.index}", "{#createCI_1.rs.body.$.id?}",
				  "{#skipTicket_1.rs.body.$.id?}", "{#getTickets_1.rs.body.$.result[{#loop_1.index}].id}",
				  "{#notify_1.rs.body.$.id}" ]
				""");

		assertThat(errorsOf(workflow)).containsExactly(
				new Found("closeTicket_1", "/draft/nodes/closeTicket_1/request/body/5", "reference-not-before"));
	}

	/** The reader is {@code request_1}, {@code if_1} or {@code loop_1}, and the workflow has only this node. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("placesOfAReference")
	void examineGivesTheErrorAtTheTextWhenEachPlaceOfANodeHoldsAnIncorrectReference(String path, String alias,
			String node) {
		assertThat(errorsOf(WorkflowFixture.withNode(alias, node)))
			.containsExactly(new Found(alias, "/draft/nodes/" + alias + path, "reference-unknown-node"));
	}

	static Stream<Arguments> placesOfAReference() {
		String url = "{ \"type\": \"request\", \"method\": \"POST\", \"url\": ";
		String request = url + "\"https://api.example.com\", \"request\": ";
		return Stream.of(
				arguments("/url", "request_1", url + UNKNOWN + " }"),
				arguments("/url", "request_1", url + "\"https://api.example.com/{#createCI_9.rs.body.$.id}\" }"),
				arguments("/url", "operation_1", "{ \"type\": \"operation\", \"connector\": \"6f1c2a\","
						+ " \"method\": \"GET\", \"url\": \"{url}/objects/{#createCI_9.rs.body.$.id}\" }"),
				arguments("/condition", "if_1",
						"{ \"type\": \"if\", \"condition\": \"{#createCI_9.rs.status} == 200\" }"),
				arguments("/items", "loop_1", "{ \"type\": \"loop\", \"items\": " + UNKNOWN + " }"),
				arguments("/request/path/id", "request_1", url + "\"https://api.example.com/tickets/:id\","
						+ " \"request\": { \"path\": { \"id\": " + UNKNOWN + " } } }"),
				arguments("/request/query/id", "request_1", request + "{ \"query\": { \"id\": " + UNKNOWN + " } } }"),
				arguments("/request/header/X-Id", "request_1",
						request + "{ \"header\": { \"X-Id\": " + UNKNOWN + " } } }"),
				arguments("/request/body", "request_1", request + "{ \"body\": " + UNKNOWN + " } }"),
				arguments("/request/body/list/1/a~1b", "request_1",
						request + "{ \"body\": { \"list\": [ 1, { \"a/b\": " + UNKNOWN + " } ] } } }"),
				arguments("/request/body/id/$oc_expr", "request_1",
						request + "{ \"body\": { \"id\": { \"$oc_expr\": " + UNKNOWN + " } } } }"));
	}

	/** The name and the body of the request hold the same reference, and only the body is a place of a reference. */
	@Test
	void examineGivesOnlyTheErrorOfTheRequestWhenTheNameOfTheNodeHoldsTheSameText() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		((ObjectNode) workflow.at("/draft/nodes/createCI_1")).put("name", "{#createCI_9.rs.body.$.id}");
		WorkflowFixture.setRequestBody(workflow, "createCI_1", UNKNOWN);

		assertThat(errorsOf(workflow)).containsExactly(
				new Found("createCI_1", "/draft/nodes/createCI_1/request/body", "reference-unknown-node"));
	}

	@Test
	void examineGivesTheErrorOfEachReferenceWhenATextHolds2IncorrectReferences() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "createCI_1",
				"\"{#createCI_9.rs.body.$.id} and {#sendReport_1.rs.body.$.id}\"");

		String path = "/draft/nodes/createCI_1/request/body";
		assertThat(errorsOf(workflow)).containsExactlyInAnyOrder(
				new Found("createCI_1", path, "reference-unknown-node"),
				new Found("createCI_1", path, "reference-not-before"));
	}

	/** The JSON Pointer names the text and not the reference, so a second error would be equal to the first. */
	@Test
	void examineGivesOneErrorWhen2ReferencesOfATextBreakTheSameRule() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "createCI_1",
				"\"{#createCI_8.rs.body.$.id} and {#createCI_9.rs.body.$.id}\"");

		assertThat(errorsOf(workflow)).containsExactly(
				new Found("createCI_1", "/draft/nodes/createCI_1/request/body", "reference-unknown-node"));
	}

	/** The reader of a text stops there, so that a text with many wrong forms costs the time of 1 only. */
	@Test
	void examineGivesOnlyTheErrorsBeforeTheWrongFormWhenATextHoldsAReferenceWithAWrongForm() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "createCI_1",
				"\"{#createCI_9.rs.body.$.id} {#webhook.body.$x} {#sendReport_1.rs.body.$.id}\"");

		String path = "/draft/nodes/createCI_1/request/body";
		assertThat(errorsOf(workflow)).containsExactlyInAnyOrder(
				new Found("createCI_1", path, "reference-unknown-node"),
				new Found("createCI_1", path, "invalid-reference"));
	}

	/** Each text has 10 conditions, and the 100 texts are in 2 nodes, because the limit applies to the workflow. */
	@Test
	void examineGivesNoErrorWhenTheReferencesOfAWorkflowHave1000FilterConditions() {
		assertThat(errorsOf(withFilterConditions(50, 50))).isEmpty();
	}

	/** The text after the text that is over the limit has an unknown node, and the examination does not come to it. */
	@Test
	void examineGivesOutsideLimitsAtTheFirstTextOverTheLimitWhenTheReferencesHaveMoreThan1000FilterConditions() {
		ObjectNode workflow = withFilterConditions(50, 50);
		((ArrayNode) workflow.at("/draft/nodes/request_2/request/body")).add("{#webhook.body.$[?(@.id)]}")
			.add("{#createCI_9.rs.body.$.id}");

		assertThat(errorsOf(workflow))
			.containsExactly(new Found("request_2", "/draft/nodes/request_2/request/body/50", "outside-limits"));
	}

	/** 1 filter can have many conditions, so the limit counts the conditions and not the filters. */
	@Test
	void examineGivesOutsideLimitsWhen1TextHasMoreThan1000FilterConditions() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "createCI_1",
				"\"" + "{#webhook.body.$[?(@.a && @.b)]}".repeat(501) + "\"");

		assertThat(errorsOf(workflow)).containsExactly(
				new Found("createCI_1", "/draft/nodes/createCI_1/request/body", "outside-limits"));
	}

	/**
	 * The path reader needs many seconds for the wrong paths of a body of almost 5 MB. The examination stops in a text
	 * at the first one, and in the workflow when the result has 100 errors, so it needs a small part of a second.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("wrongPathsOfAlmost5Megabytes")
	@Timeout(value = 4, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void examineStopsInAShortTimeWhenAlmost5MegabytesOfReferencesHaveAWrongPath(String form, String body, int errors) {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "createCI_1", "[".repeat(90) + body + "]".repeat(90));

		assertThat(errorsOf(workflow)).hasSize(errors).allMatch(error -> error.code().equals("invalid-reference"));
	}

	static Stream<Arguments> wrongPathsOfAlmost5Megabytes() {
		String wrong = "{#webhook.body.$x}";
		return Stream.of(arguments("1 text", "\"" + wrong.repeat(260_000) + "\"", 1),
				arguments("many texts", Collections.nCopies(230_000, "\"" + wrong + "\"").toString()
					.replace(", ", ","), 100));
	}

	/** Text that is no reference can hold each character of a filter. */
	@Test
	void examineGivesNoErrorWhenATextWithoutAReferenceHasMoreThan1000QuestionMarks() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "createCI_1", "\"" + "[?(@.a && @.b)] ".repeat(1_001) + "\"");

		assertThat(errorsOf(workflow)).isEmpty();
	}

	/** The node has an unknown field, the order names an unknown node, and 2 nodes have an incorrect reference. */
	@Test
	void examineGivesTheErrorsOfTheReferencesTooWhenOtherPartsOfTheWorkflowAreIncorrect() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "createCI_1", UNKNOWN);
		WorkflowFixture.setRequestBody(workflow, "getTickets_1", "\"{#sendReport_1.rs.body.$.id}\"");
		((ObjectNode) workflow.at("/draft/nodes/createCI_1")).put("colour", "red");
		((ArrayNode) workflow.at("/draft/order")).addObject().put("alias", "jump_1");

		assertThat(errorsOf(workflow)).containsExactlyInAnyOrder(
				new Found("createCI_1", "/draft/nodes/createCI_1/colour", "unknown-field"),
				new Found(null, "/draft/order/3/alias", "alias-unknown"),
				new Found("createCI_1", "/draft/nodes/createCI_1/request/body", "reference-unknown-node"),
				new Found("getTickets_1", "/draft/nodes/getTickets_1/request/body", "reference-not-before"));
	}

	/**
	 * {@code notify_1} is in no entry, so its place gives no second error, for its own references and for a reference to
	 * it. An alias that no node has is an error without a place.
	 */
	@Test
	void examineGivesNoErrorOfThePlaceWhenTheOrderDoesNotNameTheReaderOrTheNode() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		((ArrayNode) workflow.at("/draft/order/1/body/1/branches/0")).remove(0);
		WorkflowFixture.setRequestBody(workflow, "notify_1", "[ \"{#loop_1.item.$.id}\", " + UNKNOWN + " ]");
		WorkflowFixture.setRequestBody(workflow, "sendReport_1", "\"{#notify_1.rs.body.$.id}\"");

		assertThat(errorsOf(workflow)).containsExactlyInAnyOrder(
				new Found("notify_1", "/draft/nodes/notify_1", "node-not-in-order"),
				new Found("notify_1", "/draft/nodes/notify_1/request/body/1", "reference-unknown-node"));
	}

	/** Without an order, no node has a place. The form of a reference and its alias do not need the order. */
	@Test
	void examineGivesTheErrorsOfTheFormAndOfTheAliasWhenTheOrderIsNoList() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "createCI_1", UNKNOWN);
		WorkflowFixture.setRequestBody(workflow, "sendReport_1", "\"{#createCI_1}\"");
		((ObjectNode) workflow.get("draft")).put("order", "all");

		assertThat(errorsOf(workflow)).containsExactlyInAnyOrder(new Found(null, "/draft/order", "wrong-type"),
				new Found("createCI_1", "/draft/nodes/createCI_1/request/body", "reference-unknown-node"),
				new Found("sendReport_1", "/draft/nodes/sendReport_1/request/body", "invalid-reference"));
	}

	/** The nodes {@code request_1} and {@code request_2} with a list of texts, each with 1 reference of 10 conditions. */
	private static ObjectNode withFilterConditions(int textsOfTheFirst, int textsOfTheSecond) {
		String text = "\"{#webhook.body.$" + "[?(@.a && @.b == 1)]".repeat(5) + "}\"";
		String node = "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"https://api.example.com\" }";
		ObjectNode workflow = WorkflowFixture.withNode("request_1", node);
		((ObjectNode) workflow.at("/draft/nodes")).set("request_2", workflow.at("/draft/nodes/request_1").deepCopy());
		((ArrayNode) workflow.at("/draft/order")).addObject().put("alias", "request_2");
		WorkflowFixture.setRequestBody(workflow, "request_1",
				Collections.nCopies(textsOfTheFirst, text).toString());
		WorkflowFixture.setRequestBody(workflow, "request_2",
				Collections.nCopies(textsOfTheSecond, text).toString());
		return workflow;
	}

	private static List<Found> errorsOf(ObjectNode workflow) {
		return WorkflowRules.examine(WorkflowBody.parse(workflow.toString().getBytes(UTF_8)).orElseThrow())
			.errors()
			.stream()
			.map(error -> new Found(error.alias(), error.path(), error.code().code()))
			.toList();
	}

	/** An error with the text of its code, as a response gives it. */
	private record Found(String alias, String path, String code) {

	}

}
