package io.opencelium.core.workflow.rules;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rules of the references of a workflow. The examination reads each text of a node that can hold references: the
 * URL, the condition of an IF, the items of a LOOP, each text of a request at each depth, also an expression, and each
 * text of the inputs of a script. The name of a node and the code of a script hold no reference. An incorrect reference
 * gives an error with the alias of the reader, the JSON Pointer of the text and 1 of these codes:
 * <ul>
 * <li>{@code invalid-reference}: a wrong form, the request or the response of an IF, a LOOP, a Parallel or a script, or the
 * result of a node that is no script;</li>
 * <li>{@code reference-unknown-node}: no node has the alias;</li>
 * <li>{@code reference-not-before}: the node is not before the reader, or it is in another branch;</li>
 * <li>{@code reference-outside-loop}: the reader is not in the LOOP of the element, of the number or of an index;</li>
 * <li>{@code round-selector-count}: not 1 round selector for each LOOP that is around the node only, or no request
 * selector after them for the request or the response of a node with {@code split}.</li>
 * </ul>
 * An incorrect part of the workflow hides no error of a reference in another part, and it gives no second error at the
 * reference. The examination of a text stops at a reference with a wrong form.
 * <p>
 * The references of a workflow have 1,000 filter conditions or less together. The first text over the limit gets
 * {@code outside-limits}, and the examination of the references stops there.
 * <p>
 * In an expression, a reference counts only outside a quoted text. A quoted text with the characters of a reference
 * gives no error, and 2 quoted texts that look like 1 reference together hide no reference between them. An incorrect
 * expression has only its own error, and no error for its references. In each other text, a quote has no effect.
 * <p>
 * Most tests start with the correct workflow of {@link WorkflowFixture#withEachBlock()} and add references, so that the
 * workflow has exactly the errors of these references.
 */
class ReferenceRulesTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** The JSON text of a reference to a node that no test workflow has. */
	private static final String UNKNOWN = "\"{#createCI_9.rs.body.$.id}\"";

	/** A quoted text of an expression that names a node that no test workflow has. */
	private static final String QUOTED = "'{#createCI_9.rs.body.$.id}'";

	/** The row names the reader, its reference and the code. The body of the request of the reader is the reference. */
	@ParameterizedTest(name = "{0} reads {1}")
	@CsvSource(delimiter = '|', textBlock = """
			getTickets_1  | {#sendReport_1.rs.body.$.id}                              | reference-not-before
			getTickets_1  | {#createCI_1[*].rs.body.$.id}                             | reference-not-before
			getTickets_1  | {#createCI_1.rs.body.$.id}                                | reference-not-before
			getTickets_1  | {#sendReport_1.rs.body}                                   | reference-not-before
			createCI_1    | {#createCI_1.rq.body.$.id}                                | reference-not-before
			skipTicket_1  | {#createCI_1.rs.body.$.id}                                | reference-not-before
			closeTicket_1 | {#notify_1.rs.status}                                     | reference-not-before
			createCI_1    | {#getTickets_9.rs.body.$.id}                              | reference-unknown-node
			createCI_1    | {#gettickets_1.rs.body.$.id}                              | reference-unknown-node
			createCI_1    | {#loop_9.item.$.id}                                       | reference-unknown-node
			sendReport_1  | {#createCI_1[{#loop_9.index}].rs.body.$.id}               | reference-unknown-node
			sendReport_1  | {#loop_1.item.$.id}                                       | reference-outside-loop
			sendReport_1  | {#loop_1.item}                                            | reference-outside-loop
			getTickets_1  | {#loop_1.index}                                           | reference-outside-loop
			sendReport_1  | {#getTickets_1.rs.body.$.result[{#loop_1.index}].id}      | reference-outside-loop
			sendReport_1  | {#createCI_1.rs.body.$.id}                                | round-selector-count
			sendReport_1  | {#createCI_1.rs.body}                                     | round-selector-count
			sendReport_1  | {#createCI_1[*][*].rs.body.$.id}                          | round-selector-count
			closeTicket_1 | {#createCI_1[*].rs.body.$.id}                             | round-selector-count
			createCI_1    | {#getTickets_1.body.$.id}                                 | invalid-reference
			createCI_1    | {#getTickets_1.rs.body.id}                                | invalid-reference
			createCI_1    | {#getTickets_1.rs.header.Date}                            | invalid-reference
			createCI_1    | {#loop_1.item.id}                                         | invalid-reference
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

	/** The reader is after the LOOP of {@code createCI_1}. The last text is an expression. */
	@Test
	void examineGivesNoErrorWhenAReferenceHasNoPath() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "sendReport_1", """
				[ "{#getTickets_1.rs.body}", "Tickets: {#getTickets_1.rs.body?}", "{#getTickets_1.rq.body}",
				  "{#createCI_1[*].rs.body}", "{#webhook.body}", "{#getTickets_1.rs.header}", "{#getTickets_1.rq.path}",
				  "{#getTickets_1.rq.query}", "{#getTickets_1.rq.header}", "{#webhook.query}", "{#webhook.header}",
				  { "$oc_expr": "{#getTickets_1.rs.body} exists && length({#webhook.body}) > 0" } ]
				""");

		assertThat(errorsOf(workflow)).isEmpty();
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
				  "{#loop_1.item}", { "$oc_expr": "{#loop_1.item} exists" }, "{#notify_1.rs.body.$.id}" ]
				""");

		assertThat(errorsOf(workflow)).containsExactly(
				new Found("closeTicket_1", "/draft/nodes/closeTicket_1/request/body/7", "reference-not-before"));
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
				arguments("/contentType", "request_1",
						url + "\"https://api.example.com\", \"contentType\": " + UNKNOWN + " }"),
				arguments("/contentType", "operation_1", "{ \"type\": \"operation\", \"connector\": \"6f1c2a\","
						+ " \"method\": \"POST\", \"url\": \"{url}/objects\","
						+ " \"contentType\": \"text/plain; charset={#createCI_9.rs.body.$.id}\" }"),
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

	/** The engine sends the method and the names as they are, so only the values are places of a reference. */
	@Test
	void examineGivesOnlyTheErrorsOfTheValuesWhenTheMethodAndTheNamesHoldTheSameText() {
		ObjectNode workflow = WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": UNKNOWN, "url": "https://api.example.com",
				  "request": { "header": { UNKNOWN: UNKNOWN }, "body": { UNKNOWN: { UNKNOWN: "a" } } } }
				""".replace("UNKNOWN", UNKNOWN));

		assertThat(errorsOf(workflow)).containsExactly(new Found("request_1",
				"/draft/nodes/request_1/request/header/{#createCI_9.rs.body.$.id}", "reference-unknown-node"));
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

	/** {@code sendReport_1} is after the reader {@code createCI_1}. The reference is in each kind of a part. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#sendReport_1.rs.status} == QUOTED", "QUOTED != {#sendReport_1.rs.status}",
			"QUOTED orElse 'a' orElse {#sendReport_1.rs.status}", "QUOTED in ['a', {#sendReport_1.rs.status}]",
			"concat(QUOTED, lower({#sendReport_1.rs.status}))", "!{#sendReport_1.rs.status} && QUOTED == 'a'",
			"QUOTED == 'a' || {#sendReport_1.rs.status} exists", "{#sendReport_1.rs.status} !empty && QUOTED == 'a'",
			"{#sendReport_1.rs.status} matches QUOTED", "(QUOTED == 'a') == ({#sendReport_1.rs.status} == 200)" })
	void examineGivesOnlyTheErrorOfTheReferenceOutsideTheQuotedTextWhenAnExpressionHasBoth(String expression) {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		setExpressions(workflow, "createCI_1", List.of(expression.replace("QUOTED", QUOTED)));

		assertThat(errorsOf(workflow)).containsExactly(new Found("createCI_1",
				"/draft/nodes/createCI_1/request/body/0/$oc_expr", "reference-not-before"));
	}

	/** The quoted texts name an unknown node or have a wrong form. The last text of the request is no expression. */
	@Test
	void examineGivesOnlyTheErrorOfThePlainTextWhenAQuotedTextAtEachPlaceOfAnExpressionHoldsAnIncorrectReference() {
		String expression = "{ \"$oc_expr\": \"" + QUOTED + "\" }";
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("if_1", ifWith(QUOTED + " == '{#webhook.body.$x}'"));
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"['{#createCI_9', " + QUOTED + "]\" }");
		nodes.put("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets/:id",
				  "request": { "path": { "id": EXPR }, "query": { "id": EXPR }, "header": { "X-Id": EXPR },
				    "body": { "list": [ EXPR ], "text": "'{#createCI_9.rs.body.$.id}'" } } }
				""".replace("EXPR", expression));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactly(
				new Found("request_1", "/draft/nodes/request_1/request/body/text", "reference-unknown-node"));
	}

	/** Without a look at the quoted texts, the 2 quoted texts are the start and the end of 1 reference. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "'{#webhook.body.$[\"' orElse {#sendReport_1.rs.body.$.id} orElse '\"]}'",
			"'{#' orElse {#sendReport_1.rs.body.$.id} orElse '}'" })
	void examineGivesTheErrorOfTheReferenceWhenItIsBetween2QuotedTextsThatLookLike1Reference(String expression) {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		setExpressions(workflow, "createCI_1", List.of(expression));

		assertThat(errorsOf(workflow)).containsExactly(new Found("createCI_1",
				"/draft/nodes/createCI_1/request/body/0/$oc_expr", "reference-not-before"));
	}

	/** Each condition holds an incorrect reference, and only the last condition is a correct expression. */
	@Test
	void examineGivesOnlyTheErrorOfTheExpressionWhenAnIncorrectExpressionHoldsAnIncorrectReference() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("if_1", ifWith("{#createCI_9.rs.status} = 200"));
		nodes.put("if_2", ifWith("{#webhook.body.$x} == lowercase('a')"));
		nodes.put("if_3", ifWith("{#createCI_9.rs.status} matches '['"));
		nodes.put("if_4", ifWith("(".repeat(51) + "{#createCI_9.rs.status}" + ")".repeat(51)));
		nodes.put("if_5", ifWith("{#createCI_9.rs.status} == 200"));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactlyInAnyOrder(
				new Found("if_1", "/draft/nodes/if_1/condition", "invalid-expression"),
				new Found("if_2", "/draft/nodes/if_2/condition", "expression-function"),
				new Found("if_3", "/draft/nodes/if_3/condition", "expression-pattern"),
				new Found("if_4", "/draft/nodes/if_4/condition", "expression-outside-limits"),
				new Found("if_5", "/draft/nodes/if_5/condition", "reference-unknown-node"));
	}

	/** Above a limit of all patterns together, core examines no more expressions. The body is no expression. */
	@Test
	void examineGivesNoErrorOfAReferenceInALaterExpressionWhenThePatternsAreAboveTheirLimit() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("if_1", ifWith("'a' matches '(a{1000}){1000}'"));
		nodes.put("if_2", ifWith("{#createCI_9.rs.status} == 200"));
		nodes.put("request_1", "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"https://api.example.com\","
				+ " \"request\": { \"body\": " + UNKNOWN + " } }");

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactlyInAnyOrder(
				new Found("if_1", "/draft/nodes/if_1/condition", "expression-outside-limits"),
				new Found("request_1", "/draft/nodes/request_1/request/body", "reference-unknown-node"));
	}

	/**
	 * The first 2 expressions have 1,000 filter conditions in quoted texts, and the next 2 have 1,000 outside them. The
	 * fifth one has 1 more, and the examination does not come to the last one, which names an unknown node.
	 */
	@Test
	void examineCountsOnlyTheFilterConditionsOutsideTheQuotedTextsWhenExpressionsHaveBoth() {
		String reference = "{#webhook.body.$" + "[?(@.a && @.b == 1)]".repeat(5) + "}";
		String quoted = "'" + reference.repeat(50) + "'";
		String outside = "[" + String.join(", ", Collections.nCopies(50, reference)) + "]";
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		setExpressions(workflow, "createCI_1", List.of(quoted, quoted, outside, outside,
				"{#webhook.body.$[?(@.id)]} exists", "{#createCI_9.rs.status} == 200"));

		assertThat(errorsOf(workflow)).containsExactly(
				new Found("createCI_1", "/draft/nodes/createCI_1/request/body/4/$oc_expr", "outside-limits"));
	}

	@Test
	void examineGivesRoundSelectorCountOnlyForAWrongNumberOfSelectorsWhenADividedNodeIsInALoopBeforeTheReader() {
		ObjectNode workflow = withADividedNodeInTheLoop();
		WorkflowFixture.setRequestBody(workflow, "sendReport_1", """
				[ "{#createCI_1[*][*].rs.body.$.id}", "{#createCI_1[0][-1].rs.status}",
				  "Tickets: {#createCI_1[*][-1].rq.body.$.tickets?}", "{#createCI_1[*][*].failed}",
				  "{#createCI_1[*].failed}", { "$oc_expr": "length({#createCI_1[0][*].rs.header.$.Location}) > 0" },
				  "{#createCI_1[*].rs.body.$.id}", "{#createCI_1[*][*][*].rs.body.$.id}", "{#createCI_1.failed}",
				  "{#createCI_1[*][*][*].failed}" ]
				""");

		assertThat(errorsOf(workflow)).containsExactly(
				new Found("sendReport_1", "/draft/nodes/sendReport_1/request/body/6", "round-selector-count"),
				new Found("sendReport_1", "/draft/nodes/sendReport_1/request/body/7", "round-selector-count"),
				new Found("sendReport_1", "/draft/nodes/sendReport_1/request/body/8", "round-selector-count"),
				new Found("sendReport_1", "/draft/nodes/sendReport_1/request/body/9", "round-selector-count"));
	}

	@Test
	void examineGivesRoundSelectorCountOnlyForAWrongNumberOfSelectorsWhenTheReaderIsInTheLoopOfTheDividedNode() {
		ObjectNode workflow = withADividedNodeInTheLoop();
		WorkflowFixture.setRequestBody(workflow, "closeTicket_1", """
				[ "{#createCI_1[*].rs.body.$.id}", "{#createCI_1[-1].rq.body.$.tickets}", "{#createCI_1[*].failed}",
				  "{#createCI_1.failed}", "{#createCI_1[{#loop_1.index}].rs.status}", "{#createCI_1.rs.body.$.id}",
				  "{#createCI_1[*][*].rs.body.$.id}", "{#createCI_1[*][*].failed}" ]
				""");

		assertThat(errorsOf(workflow)).containsExactly(
				new Found("closeTicket_1", "/draft/nodes/closeTicket_1/request/body/5", "round-selector-count"),
				new Found("closeTicket_1", "/draft/nodes/closeTicket_1/request/body/6", "round-selector-count"),
				new Found("closeTicket_1", "/draft/nodes/closeTicket_1/request/body/7", "round-selector-count"));
	}

	/** {@code notify_1} reads the first request, because its reference must be correct too. */
	private static ObjectNode withADividedNodeInTheLoop() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "createCI_1", "{ \"tickets\": \"{#loop_1.item.$.tickets}\" }");
		((ObjectNode) workflow.at("/draft/nodes/createCI_1")).putObject("split")
			.put("list", "$.tickets")
			.put("maxItems", 100);
		WorkflowFixture.setRequestBody(workflow, "notify_1", "\"CI {#createCI_1[0].rs.body.$.id}\"");
		return workflow;
	}

	/** The texts are at each place of a node that can hold a reference, before, in and after the LOOP of the script. */
	@Test
	void examineGivesNoErrorAndNoWarningWhenLaterNodesReadTheResultsOfScripts() {
		ObjectNode workflow = withScripts();
		((ObjectNode) workflow.at("/draft/nodes/loop_1")).put("items", "{#script_1.result.$.tickets[*]}");
		((ObjectNode) workflow.at("/draft/nodes/if_1")).put("condition", "{#script_1.result.$.open} > 0");
		WorkflowFixture.setRequestBody(workflow, "closeTicket_1", """
				[ "{#script_2.result}", "{#script_1.result.$.tickets[{#loop_1.index}].id}" ]
				""");
		WorkflowFixture.setRequestBody(workflow, "sendReport_1", """
				[ "{#script_1.result}", "{#script_1.result.$}", "Open: {#script_1.result.$.open?}", "{#script_2[*].result}",
				  "{#script_2[-1].result.$.id}", "{#script_1.result.$.host}, {#script_3[0].result.$.owner}",
				  { "$oc_expr": "{#script_1.result.$.open} > 0 && length({#script_2[*].result.$.id}) > 0" } ]
				""");
		((ObjectNode) workflow.at("/draft/nodes/sendReport_1"))
			.put("url", "https://mail.example.com/{#script_1.result.$.area}/reports")
			.put("contentType", "{#script_1.result.$.format}");
		((ObjectNode) workflow.at("/draft/nodes/sendReport_1/request")).putObject("header")
			.put("X-Source", "{#script_1.result.$.system}-{#script_1.result.$.version}");

		assertThat(errorsOf(workflow)).as("the errors").isEmpty();
		assertThat(examine(workflow).warnings()).as("the warnings").isEmpty();
	}

	/** The row names the reader, its reference and the code. The body of the request of the reader is the reference. */
	@ParameterizedTest(name = "{0} reads {1}")
	@CsvSource(delimiter = '|', textBlock = """
			getTickets_1  | {#script_1.result.$.open}                          | reference-not-before
			getTickets_1  | {#script_2[*].result}                              | reference-not-before
			skipTicket_1  | {#script_2.result}                                 | reference-not-before
			closeTicket_1 | {#script_3.result}                                 | reference-not-before
			sendReport_1  | {#script_9.result.$.open}                          | reference-unknown-node
			sendReport_1  | {#Script_1.result}                                 | reference-unknown-node
			sendReport_1  | {#script_1.result.$.list[{#loop_1.index}]}         | reference-outside-loop
			sendReport_1  | {#script_2.result.$.id}                            | round-selector-count
			sendReport_1  | {#script_1[*].result}                              | round-selector-count
			sendReport_1  | {#script_1.rs.body}                                | invalid-reference
			sendReport_1  | {#script_1.rs.body.$.open}                         | invalid-reference
			sendReport_1  | {#script_1.rs.status}                              | invalid-reference
			sendReport_1  | {#script_1.rq.body.$.open}                         | invalid-reference
			sendReport_1  | {#getUser_1.result}                                | invalid-reference
			sendReport_1  | {#getUser_1.result.$.phone}                        | invalid-reference
			sendReport_1  | {#getTickets_1.result.$.id}                        | invalid-reference
			sendReport_1  | {#loop_1.result}                                   | invalid-reference
			closeTicket_1 | {#if_1.result}                                     | invalid-reference
			sendReport_1  | {#script_1.result.open}                            | invalid-reference
			""")
	void examineGivesTheCodeOfTheRuleWhenAReferenceToAResultIsIncorrect(String reader, String reference, String code) {
		ObjectNode workflow = withScripts();
		WorkflowFixture.setRequestBody(workflow, reader, "\"" + reference + "\"");

		assertThat(errorsOf(workflow))
			.containsExactly(new Found(reader, "/draft/nodes/" + reader + "/request/body", code));
	}

	@Test
	void examineGivesNoErrorWhenTheInputsOfScriptsReadDataBeforeThem() {
		ObjectNode workflow = withScripts();
		setInput(workflow, "script_1", """
				[ "{#getTickets_1.rs.body.$.result}", "{#getUser_1.rs.body}", "{#webhook.body}", "{#global.limit}",
				  { "phone": { "$oc_expr": "{#getUser_1.rs.body.$.phone?} orElse 'none'" } }, "{##createCI_9.rs.body}" ]
				""");
		setInput(workflow, "script_2", """
				[ "{#script_1.result}", "{#loop_1.item.$}", "Round {#loop_1.index}", "{#createCI_1.rs.body.$.id}" ]
				""");

		assertThat(errorsOf(workflow)).isEmpty();
	}

	/** The row names the script, the value of its input {@code data}, the path of the text in the input, and the code. */
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			script_1 | "{#sendReport_1.rs.body.$.id}"                         | ``        | reference-not-before
			script_1 | "Id {#createCI_1[*].rs.body.$.id}"                     | ``        | reference-not-before
			script_1 | "{#script_1.result}"                                   | ``        | reference-not-before
			script_1 | "{#script_2[*].result}"                                | ``        | reference-not-before
			script_3 | "{#closeTicket_1.rs.body}"                             | ``        | reference-not-before
			script_1 | [ 1, { "a/b": "{#sendReport_1.rs.status}" } ]          | /1/a~1b   | reference-not-before
			script_1 | { "$oc_expr": "{#sendReport_1.rs.status} == 200" }     | /$oc_expr | reference-not-before
			script_1 | "{#createCI_9.rs.body.$.id}"                           | ``        | reference-unknown-node
			script_1 | "{#loop_1.item.$.id}"                                  | ``        | reference-outside-loop
			script_1 | "{#getTickets_1[*].rs.body}"                           | ``        | round-selector-count
			script_1 | "{#getTickets_1.rs.body.id}"                           | ``        | invalid-reference
			script_1 | "{#getTickets_1.result}"                               | ``        | invalid-reference
			""")
	void examineGivesTheErrorAtTheTextWhenAnInputOfAScriptHasAnIncorrectReference(String script, String input,
			String path, String code) {
		ObjectNode workflow = withScripts();
		setInput(workflow, script, input);

		assertThat(errorsOf(workflow))
			.containsExactly(new Found(script, "/draft/nodes/" + script + "/inputs/data" + path, code));
	}

	/** The input has 1,000 filter conditions, and the reference to a result has 1 more. */
	@Test
	void examineCountsTheFilterConditionsOfAnInputAndOfAReferenceToAResultWhenAWorkflowHasBoth() {
		ObjectNode workflow = withScripts();
		setInput(workflow, "script_1", "\"" + "{#webhook.body.$[?(@.a && @.b)]}".repeat(500) + "\"");
		assertThat(errorsOf(workflow)).as("the errors with 1,000 filter conditions").isEmpty();

		WorkflowFixture.setRequestBody(workflow, "sendReport_1", "\"{#script_1.result.$.tickets[?(@.id)]}\"");

		assertThat(errorsOf(workflow)).as("the errors with 1,001 filter conditions").singleElement()
			.returns("outside-limits", Found::code);
	}

	private static String ifWith(String condition) {
		return "{ \"type\": \"if\", \"condition\": \"" + condition + "\" }";
	}

	/** Gives the node a request whose body is the list of the expressions. */
	private static void setExpressions(ObjectNode workflow, String alias, List<String> expressions) {
		WorkflowFixture.setRequestBody(workflow, alias, "[]");
		ArrayNode body = (ArrayNode) workflow.at("/draft/nodes/" + alias + "/request/body");
		expressions.forEach(expression -> body.addObject().put("$oc_expr", expression));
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

	/**
	 * The correct workflow of {@link WorkflowFixture#withEachBlock()} with 4 more nodes. The connector operation
	 * {@code getUser_1} and then {@code script_1} are between {@code getTickets_1} and the LOOP. The node {@code script_2} is
	 * after {@code createCI_1} in {@code then} of the IF, and {@code script_3} is after {@code notify_1} in the first branch
	 * of the Parallel.
	 */
	private static ObjectNode withScripts() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		addNode(workflow, "script_2", "/draft/order/1/body/0/then", 1).put("type", "script").put("code", "return 5;");
		addNode(workflow, "script_3", "/draft/order/1/body/1/branches/0", 1).put("type", "script")
			.put("code", "return 5;");
		addNode(workflow, "script_1", "/draft/order", 1).put("type", "script").put("code", "return { open: 5 };");
		addNode(workflow, "getUser_1", "/draft/order", 1).put("type", "operation")
			.put("connector", "6f1c2a")
			.put("method", "GET")
			.put("url", "{url}/users");
		return workflow;
	}

	/**
	 * @param list  the JSON Pointer of the list in the order that gets the entry of the node
	 * @param index the index of the entry in the list
	 * @return the new node, without a field
	 */
	private static ObjectNode addNode(ObjectNode workflow, String alias, String list, int index) {
		((ArrayNode) workflow.at(list)).insertObject(index).put("alias", alias);
		return ((ObjectNode) workflow.at("/draft/nodes")).putObject(alias);
	}

	/** Gives the script 1 input with the name {@code data}. */
	private static void setInput(ObjectNode workflow, String script, String input) {
		((ObjectNode) workflow.at("/draft/nodes/" + script)).putObject("inputs").set("data", JSON.readTree(input));
	}

	private static CheckResult examine(ObjectNode workflow) {
		return WorkflowRules.examine(WorkflowBody.parse(workflow.toString().getBytes(UTF_8)).orElseThrow());
	}

	private static List<Found> errorsOf(ObjectNode workflow) {
		return examine(workflow).errors()
			.stream()
			.map(error -> new Found(error.alias(), error.path(), error.code().code()))
			.toList();
	}

	/** An error with the text of its code, as a response gives it. */
	private record Found(String alias, String path, String code) {

	}

}
