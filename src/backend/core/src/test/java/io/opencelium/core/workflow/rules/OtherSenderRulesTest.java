package io.opencelium.core.workflow.rules;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.core.variables.facts.VariableFacts;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.reference.ReferencePath;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rule for a change of a workflow by an OpenCelium user who is not its owner. A run uses the access levels of the
 * owner, so a new node could send the data of a connector of the owner to an address of the sender. Thus such a sender
 * needs {@code execute} on the connector of each node and on each global variable that a node names, also for a node
 * without a change: {@code connector-not-usable} and {@code global-variable-not-usable} are an error at each node.
 * <p>
 * This applies to a change of the order, and to a new, a changed and a removed node. It does not apply to a change of only
 * the workflow name, the description, the layout or the name of a node: a node without a change then gives a warning, as
 * for the owner. The rule changes no other code: each other warning at a node without a change stays a warning, and a read
 * of the headers with a secret stays an error.
 * <p>
 * The rule examines the changed workflow and not the stored one, so such a sender can repair the workflow in the same
 * request. A field with an incorrect JSON type gives its error, and the comparison with the stored workflow does not fail.
 * <p>
 * The stored workflow of the tests has 2 connector operations with a connector that the sender cannot use, and
 * {@code sendReport_1} names a global variable that the sender cannot use. No change of the tests changes these 3 nodes, if
 * its test does not say it.
 */
class OtherSenderRulesTest {

	private static final String NOT_USABLE_KEY = "8b20d4";

	private static final String STORED = """
			{
			  "name": "Sync tickets",
			  "description": "Makes a CI for each open ticket.",
			  "draft": {
			    "nodes": {
			      "getTickets_1": { "type": "operation", "connector": "8b20d4", "method": "GET", "url": "{url}/tickets" },
			      "if_1": { "type": "if", "condition": "{#getTickets_1.rs.body.$.count} > 0" },
			      "createCI_1": { "type": "operation", "connector": "8b20d4", "method": "POST", "url": "{url}/objects" },
			      "request_1": { "type": "request", "method": "GET", "url": "https://api.example.com/tickets" },
			      "sendReport_1": { "type": "request", "method": "POST", "url": "https://mail.example.com/reports",
			        "request": { "body": "{#global.limit}" } }
			    },
			    "order": [
			      { "alias": "getTickets_1" },
			      { "alias": "if_1", "then": [ { "alias": "createCI_1" } ], "else": [] },
			      { "alias": "request_1" },
			      { "alias": "sendReport_1" }
			    ],
			    "layout": { "getTickets_1": { "x": 80, "y": 120 } }
			  }
			}
			""";

	private static final Tuple TICKETS_NOT_USABLE = tuple("getTickets_1", "/draft/nodes/getTickets_1/connector",
			"connector-not-usable");

	private static final Tuple CI_NOT_USABLE = tuple("createCI_1", "/draft/nodes/createCI_1/connector",
			"connector-not-usable");

	private static final Tuple LIMIT_NOT_USABLE = tuple("sendReport_1", "/draft/nodes/sendReport_1/request/body",
			"global-variable-not-usable");

	private static final VariableFacts NOT_USABLE = new VariableFacts(false, false, false, Set.of());

	private static final VariableFacts USABLE = new VariableFacts(true, true, false, Set.of());

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** The key of the only connector that the sender can use, which is not the one of the stored workflow at first. */
	private String usableKey = "6f1c2a";

	/** The facts of each global variable for the sender; each other name is not usable. */
	private final Map<String, VariableFacts> variables = new HashMap<>();

	private final UnaryOperator<Set<String>> usable = keys -> keys.stream()
		.filter(key -> key.equals(usableKey))
		.collect(Collectors.toSet());

	private final BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> facts = (pathsByName,
			_) -> pathsByName.keySet()
		.stream()
		.collect(Collectors.toMap(Function.identity(), name -> variables.getOrDefault(name, NOT_USABLE)));

	@ParameterizedTest(name = "{0}")
	@MethodSource("changesOfTheNodesOrTheOrder")
	void examineGivesAnErrorAtEachNodeThatIsNotUsableWhenAnotherSenderChangesOneNodeOrTheOrder(String form,
			Consumer<ObjectNode> change) {
		CheckResult result = examine(changed(change), json(STORED), false);

		assertThat(findings(result.errors())).as("the errors")
			.containsExactlyInAnyOrder(TICKETS_NOT_USABLE, CI_NOT_USABLE, LIMIT_NOT_USABLE);
		assertThat(findings(result.warnings())).as("the warnings").isEmpty();
	}

	/** The same changes, but only the sender is another one. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("changesOfTheNodesOrTheOrder")
	void examineGivesAWarningAtEachNodeWithoutAChangeWhenTheOwnerChangesAnotherNodeOrTheOrder(String form,
			Consumer<ObjectNode> change) {
		CheckResult result = examine(changed(change), json(STORED), true);

		assertThat(findings(result.errors())).as("the errors").isEmpty();
		assertThat(findings(result.warnings())).as("the warnings")
			.containsExactlyInAnyOrder(TICKETS_NOT_USABLE, CI_NOT_USABLE, LIMIT_NOT_USABLE);
	}

	static Stream<Arguments> changesOfTheNodesOrTheOrder() {
		return Stream.of(arguments("a new node", change(workflow -> {
			addRequest(workflow, "request_2");
			orderOf(workflow).addObject().put("alias", "request_2");
		})), arguments("another URL of a node",
				change(workflow -> nodeOf(workflow, "request_1").put("url", "https://other.example.com/tickets"))),
				arguments("a removed node", change(workflow -> {
					nodesOf(workflow).remove("request_1");
					orderOf(workflow).remove(2);
				})), arguments("another alias of a node", change(workflow -> {
					nodesOf(workflow).set("request_2", nodesOf(workflow).remove("request_1"));
					((ObjectNode) orderOf(workflow).get(2)).put("alias", "request_2");
				})), arguments("another place in the same list",
						change(workflow -> orderOf(workflow).add(orderOf(workflow).remove(2)))),
				arguments("a place in another list", change(workflow -> ((ArrayNode) workflow.at("/draft/order/1/else"))
					.add(orderOf(workflow).remove(2)))));
	}

	/** The order has no entry of the new node, which is an error of its own, so only the new node is a change. */
	@Test
	void examineGivesAnErrorAtEachNodeThatIsNotUsableWhenAnotherSenderAddsANodeAndTheOrderStays() {
		ObjectNode workflow = changed(change(sent -> addRequest(sent, "request_2")));

		CheckResult result = examine(workflow, json(STORED), false);

		assertThat(findings(result.errors())).as("the errors")
			.containsExactlyInAnyOrder(TICKETS_NOT_USABLE, CI_NOT_USABLE, LIMIT_NOT_USABLE,
					tuple("request_2", "/draft/nodes/request_2", "node-not-in-order"));
		assertThat(findings(result.warnings())).as("the warnings").isEmpty();
	}

	/** The order still names the removed node, which is an error of its own, so only the removed node is a change. */
	@Test
	void examineGivesAnErrorAtEachNodeThatIsNotUsableWhenAnotherSenderRemovesANodeAndTheOrderStays() {
		ObjectNode workflow = changed(change(sent -> nodesOf(sent).remove("request_1")));

		CheckResult result = examine(workflow, json(STORED), false);

		assertThat(findings(result.errors())).as("the errors")
			.containsExactlyInAnyOrder(TICKETS_NOT_USABLE, CI_NOT_USABLE, LIMIT_NOT_USABLE,
					tuple(null, "/draft/order/2/alias", "alias-unknown"));
		assertThat(findings(result.warnings())).as("the warnings").isEmpty();
	}

	/** A missing list is an error of its own. It is not the empty list of the stored entry, so the order has a change. */
	@Test
	void examineGivesAnErrorAtEachNodeThatIsNotUsableWhenAnotherSenderRemovesTheEmptyElseOfAnEntry() {
		ObjectNode workflow = changed(change(sent -> ((ObjectNode) orderOf(sent).get(1)).remove("else")));

		CheckResult result = examine(workflow, json(STORED), false);

		assertThat(findings(result.errors())).as("the errors")
			.containsExactlyInAnyOrder(TICKETS_NOT_USABLE, CI_NOT_USABLE, LIMIT_NOT_USABLE,
					tuple("if_1", "/draft/order/1/else", "missing-field"));
		assertThat(findings(result.warnings())).as("the warnings").isEmpty();
	}

	/** The {@code if_1} has no node in its 2 lists any more, which is the only finding. */
	@Test
	void examineGivesNoErrorWhenAnotherSenderRemovesEachNodeWithTheConnectorThatIsNotUsable() {
		variables.put("limit", USABLE);
		ObjectNode workflow = changed(change(sent -> {
			nodesOf(sent).remove(List.of("getTickets_1", "createCI_1"));
			nodeOf(sent, "if_1").put("condition", "true");
			((ArrayNode) sent.at("/draft/order/1/then")).remove(0);
			orderOf(sent).remove(0);
		}));

		CheckResult result = examine(workflow, json(STORED), false);

		assertThat(findings(result.errors())).as("the errors").isEmpty();
		assertThat(findings(result.warnings())).as("the warnings")
			.containsExactly(tuple("if_1", "/draft/order/0", "block-empty"));
	}

	@Test
	void examineGivesNoErrorAndNoWarningWhenAnotherSenderGivesEachNodeAConnectorThatIsUsable() {
		variables.put("limit", USABLE);
		ObjectNode workflow = changed(change(sent -> {
			nodeOf(sent, "getTickets_1").put("connector", usableKey);
			nodeOf(sent, "createCI_1").put("connector", usableKey);
		}));

		CheckResult result = examine(workflow, json(STORED), false);

		assertThat(findings(result.errors())).as("the errors").isEmpty();
		assertThat(findings(result.warnings())).as("the warnings").isEmpty();
	}

	/** Without readable nodes, no node can have an error. An order that is no list differs from the stored order. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("changesToAnIncorrectType")
	void examineGivesTheErrorOfTheFieldWhenAnotherSenderSendsAnIncorrectJsonType(String form,
			Consumer<ObjectNode> change, List<Tuple> errors) {
		CheckResult result = examine(changed(change), json(STORED), false);

		assertThat(findings(result.errors())).as("the errors").containsExactlyInAnyOrderElementsOf(errors);
		assertThat(findings(result.warnings())).as("the warnings").isEmpty();
	}

	static Stream<Arguments> changesToAnIncorrectType() {
		return Stream.of(
				arguments("the draft is null", change(workflow -> workflow.putNull("draft")),
						List.of(tuple(null, "/draft", "wrong-type"))),
				arguments("the nodes are null", change(workflow -> draftIn(workflow).putNull("nodes")),
						List.of(tuple(null, "/draft/nodes", "wrong-type"))),
				arguments("the nodes are a list", change(workflow -> draftIn(workflow).putArray("nodes").addObject()),
						List.of(tuple(null, "/draft/nodes", "wrong-type"))),
				arguments("the order is null", change(workflow -> draftIn(workflow).putNull("order")),
						List.of(tuple(null, "/draft/order", "wrong-type"), TICKETS_NOT_USABLE, CI_NOT_USABLE,
								LIMIT_NOT_USABLE)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("changesOfOtherParts")
	void examineGivesAWarningAtEachNodeThatIsNotUsableWhenAnotherSenderChangesNoNodeAndNotTheOrder(String form,
			Consumer<ObjectNode> change) {
		CheckResult result = examine(changed(change), json(STORED), false);

		assertThat(findings(result.errors())).as("the errors").isEmpty();
		assertThat(findings(result.warnings())).as("the warnings")
			.containsExactlyInAnyOrder(TICKETS_NOT_USABLE, CI_NOT_USABLE, LIMIT_NOT_USABLE);
	}

	static Stream<Arguments> changesOfOtherParts() {
		return Stream.of(arguments("no change", change(workflow -> {
		})), arguments("another place in the layout",
				change(workflow -> ((ObjectNode) workflow.at("/draft/layout/getTickets_1")).put("x", 160))),
				arguments("no layout any more", change(workflow -> ((ObjectNode) workflow.get("draft")).remove("layout"))),
				arguments("another workflow name", change(workflow -> workflow.put("name", "Sync orders"))),
				arguments("no description any more", change(workflow -> workflow.remove("description"))),
				arguments("a new name of each node", change(workflow -> nodesOf(workflow)
					.forEach(node -> ((ObjectNode) node).put("name", "New name")))),
				arguments("the nodes and the keys of an entry in another order", change(workflow -> {
					nodesOf(workflow).set("getTickets_1", nodesOf(workflow).remove("getTickets_1"));
					ObjectNode entry = (ObjectNode) orderOf(workflow).get(1);
					entry.set("alias", entry.remove("alias"));
				})));
	}

	/** The owner changes 1 of the 3 nodes, so only that node has an error. */
	@Test
	void examineGivesAnErrorOnlyAtTheChangedNodeWhenTheOwnerChangesANodeThatIsNotUsable() {
		ObjectNode workflow = changed(change(sent -> nodeOf(sent, "createCI_1").put("method", "PUT")));

		CheckResult result = examine(workflow, json(STORED), true);

		assertThat(findings(result.errors())).as("the errors").containsExactly(CI_NOT_USABLE);
		assertThat(findings(result.warnings())).as("the warnings")
			.containsExactlyInAnyOrder(TICKETS_NOT_USABLE, LIMIT_NOT_USABLE);
	}

	@Test
	void examineGivesNoErrorAndNoWarningWhenAnotherSenderAddsANodeAndEachConnectorAndGlobalVariableIsUsable() {
		usableKey = NOT_USABLE_KEY;
		variables.put("limit", USABLE);
		ObjectNode workflow = changed(change(sent -> {
			nodesOf(sent).set("closeTicket_1", nodeOf(sent, "getTickets_1").deepCopy());
			orderOf(sent).addObject().put("alias", "closeTicket_1");
		}));

		CheckResult result = examine(workflow, json(STORED), false);

		assertThat(findings(result.errors())).as("the errors").isEmpty();
		assertThat(findings(result.warnings())).as("the warnings").isEmpty();
	}

	/**
	 * A result has 100 warnings or less. The 101 empty LOOP nodes of the sender use each of them, and they must not hide
	 * that the sender cannot use the connector of a node without a change.
	 */
	@Test
	void examineGivesAnErrorAtEachNodeThatIsNotUsableWhenAnotherSenderAdds101NodesWithAWarning() {
		ObjectNode workflow = changed(change(sent -> IntStream.range(0, 101).forEach(number -> {
			nodesOf(sent).putObject("loop_" + number)
				.put("type", "loop")
				.put("items", "{#getTickets_1.rs.body.$.result[*]}");
			orderOf(sent).addObject().put("alias", "loop_" + number).putArray("body");
		})));

		CheckResult result = examine(workflow, json(STORED), false);

		assertThat(findings(result.errors())).as("the errors")
			.containsExactlyInAnyOrder(TICKETS_NOT_USABLE, CI_NOT_USABLE, LIMIT_NOT_USABLE);
		assertThat(result.warnings()).as("the warnings")
			.hasSize(100)
			.allMatch(warning -> warning.code() == CheckCode.BLOCK_EMPTY);
	}

	/**
	 * The sender can use each connector and each global variable. But the workflow limit of {@code limit} does not have the
	 * workflow any more, and {@code chatToken} does not have the address of its node any more.
	 */
	@Test
	void examineKeepsEachOtherWarningOfANodeWithoutAChangeWhenAnotherSenderChangesANode() {
		usableKey = NOT_USABLE_KEY;
		variables.put("limit", new VariableFacts(true, false, false, Set.of()));
		variables.put("chatToken", new VariableFacts(true, true, true, Set.of()));
		ObjectNode stored = json(STORED);
		addRequest(stored, "sendMessage_1").putObject("request").putObject("header").put("X-Token", "{#global.chatToken}");
		orderOf(stored).addObject().put("alias", "sendMessage_1");
		ObjectNode workflow = stored.deepCopy();
		nodeOf(workflow, "request_1").put("method", "POST");

		CheckResult result = examine(workflow, stored, false);

		assertThat(findings(result.errors())).as("the errors").isEmpty();
		assertThat(findings(result.warnings())).as("the warnings")
			.containsExactlyInAnyOrder(
					tuple("sendReport_1", "/draft/nodes/sendReport_1/request/body", "global-variable-outside-limit"),
					tuple("sendMessage_1", "/draft/nodes/sendMessage_1/request/header/X-Token",
							"secret-address-refused"));
	}

	/**
	 * The new node {@code report_1} reads the header of a node without a change. The stored header holds the secret, also
	 * when the sender cannot use it, so the read keeps its error next to the new error at the header.
	 */
	@Test
	void examineKeepsTheErrorOfAReadOfTheHeaderWithASecretWhenAnotherSenderCannotUseTheSecret() {
		usableKey = NOT_USABLE_KEY;
		variables.put("limit", USABLE);
		variables.put("chatToken", new VariableFacts(false, false, true, Set.of()));
		ObjectNode stored = json(STORED);
		addRequest(stored, "sendMessage_1").putObject("request").putObject("header").put("X-Token", "{#global.chatToken}");
		orderOf(stored).addObject().put("alias", "sendMessage_1");
		ObjectNode workflow = stored.deepCopy();
		addRequest(workflow, "report_1").putObject("request").put("body", "{#sendMessage_1.rq.header.$['X-Token']}");
		orderOf(workflow).addObject().put("alias", "report_1");

		CheckResult result = examine(workflow, stored, false);

		assertThat(findings(result.errors())).as("the errors")
			.containsExactlyInAnyOrder(
					tuple("sendMessage_1", "/draft/nodes/sendMessage_1/request/header/X-Token",
							"global-variable-not-usable"),
					tuple("report_1", "/draft/nodes/report_1/request/body", "secret-read-by-reference"));
		assertThat(findings(result.warnings())).as("the warnings").isEmpty();
	}

	/** Examines the sent workflow as a change of the stored one. */
	private CheckResult examine(ObjectNode sent, ObjectNode stored, boolean sentByTheOwner) {
		return WorkflowRules.examine(body(sent), storedNodesOf(stored), storedOrderOf(stored), sentByTheOwner, usable,
				facts);
	}

	/** Gives the compiler the type of a change, so that a list of arguments can hold it. */
	private static Consumer<ObjectNode> change(Consumer<ObjectNode> change) {
		return change;
	}

	/** The stored workflow with the change. */
	private static ObjectNode changed(Consumer<ObjectNode> change) {
		ObjectNode workflow = json(STORED);
		change.accept(workflow);
		return workflow;
	}

	private static ObjectNode json(String workflow) {
		return (ObjectNode) JSON.readTree(workflow);
	}

	private static ObjectNode draftIn(ObjectNode workflow) {
		return (ObjectNode) workflow.get("draft");
	}

	private static ObjectNode nodesOf(ObjectNode workflow) {
		return (ObjectNode) workflow.at("/draft/nodes");
	}

	private static ObjectNode nodeOf(ObjectNode workflow, String alias) {
		return (ObjectNode) nodesOf(workflow).get(alias);
	}

	private static ArrayNode orderOf(ObjectNode workflow) {
		return (ArrayNode) workflow.at("/draft/order");
	}

	/** Adds a correct raw request to the nodes, without an entry in the order. */
	private static ObjectNode addRequest(ObjectNode workflow, String alias) {
		return nodesOf(workflow).putObject(alias)
			.put("type", "request")
			.put("method", "POST")
			.put("url", "https://api.example.com/messages");
	}

	private static WorkflowBody body(ObjectNode workflow) {
		return WorkflowBody.parse(workflow.toString().getBytes(UTF_8)).orElseThrow();
	}

	/** The nodes by alias, as a read of the database gives them after a save of the workflow. */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> storedNodesOf(ObjectNode workflow) {
		Map<String, Object> nodes = (Map<String, Object>) draftOf(workflow).get("nodes");
		return nodes.entrySet()
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, node -> asARead(node.getValue())));
	}

	/** The entries of the order, as a read of the database gives them after a save of the workflow. */
	private static List<?> storedOrderOf(ObjectNode workflow) {
		return (List<?>) asARead(draftOf(workflow).get("order"));
	}

	private static Map<?, ?> draftOf(ObjectNode workflow) {
		return (Map<?, ?>) body(workflow).fields().get("draft");
	}

	private static Object asARead(Object part) {
		return StoredJson.fromStored(StoredJson.toStored(part));
	}

	private static List<Tuple> findings(List<Finding> findings) {
		return findings.stream()
			.map(finding -> tuple(finding.alias(), finding.path(), finding.code().code()))
			.toList();
	}

}
