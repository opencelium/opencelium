package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The comparison of the nodes of a workflow with the nodes of the stored workflow. A connector that the OpenCelium user
 * cannot use is an error at a new node and at a changed node, and a warning at a node without a change. A node has a
 * change when a field other than {@code name} differs from the stored node with the same alias. 2 numbers with the same
 * value are the same number, and the order of the keys of an object has no effect.
 * <p>
 * The stored nodes of each test went through the stored form of a JSON value, so a number has the Java type that a read
 * of the database gives.
 */
class NodeComparisonTest {

	private static final String ALIAS = "createCI_1";

	private static final String NOT_USABLE_KEY = "8b20d4";

	private static final String USABLE_KEY = "6f1c2a";

	/** The connector keys of each question, in the order of the questions. */
	private final List<Set<String>> questions = new ArrayList<>();

	/** Gives only keys of the question, as the connector feature does. */
	private final UnaryOperator<Set<String>> usable = keys -> {
		questions.add(keys);
		return keys.stream().filter(USABLE_KEY::equals).collect(Collectors.toSet());
	};

	@ParameterizedTest(name = "{0}")
	@MethodSource("nodesWithoutAChange")
	void examineGivesAWarningAndNoErrorWhenTheNodeHasNoChangeAndItsConnectorIsNotUsable(String form, String stored,
			String sent) {
		CheckResult result = WorkflowRules.examine(workflow(Map.of(ALIAS, sent)), storedNodes(Map.of(ALIAS, stored)),
				usable);

		assertThat(result.errors()).as("the errors").isEmpty();
		assertThat(findings(result.warnings())).as("the warnings").containsExactly(notUsable(ALIAS));
	}

	static Stream<Arguments> nodesWithoutAChange() {
		String node = operation("");
		return Stream.of(arguments("the same node", node, node),
				arguments("a new name", node, operation(", \"name\": \"Make a CI\"")),
				arguments("another name", operation(", \"name\": \"Make a CI\""), operation(", \"name\": \"New CI\"")),
				arguments("no name any more", operation(", \"name\": \"Make a CI\""), node),
				arguments("the keys in another order",
						operation(", \"request\": { \"query\": { \"a\": 1, \"b\": 2 }, \"header\": {} }"),
						"{ \"request\": { \"header\": {}, \"query\": { \"b\": 2, \"a\": 1 } }, \"url\": \"{url}/objects\","
								+ " \"method\": \"POST\", \"connector\": \"8b20d4\", \"type\": \"operation\" }"),
				arguments("a whole number and the same number with a fraction of 0", withBody("1"), withBody("1.0")),
				arguments("a number with a 0 at its end", withBody("1.50"), withBody("1.5")),
				arguments("a number with an exponent", withBody("100"), withBody("1E+2")),
				arguments("a whole number that is too large for a long", withBody("12345678901234567890"),
						withBody("12345678901234567890")),
				arguments("a number in an object in a list", withBody("[ { \"price\": 1 }, null ]"),
						withBody("[ { \"price\": 1.00 }, null ]")),
				arguments("keys with a meaning for the database",
						withBody("{ \"$set\": 1, \"_class\": \"x\", \"%\": 2, \"\": 3, \"a.b\": 4 }"),
						withBody("{ \"$set\": 1, \"_class\": \"x\", \"%\": 2, \"\": 3, \"a.b\": 4 }")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("nodesWithAChange")
	void examineGivesAnErrorAndNoWarningWhenTheNodeHasAChangeAndItsConnectorIsNotUsable(String form, String stored,
			String sent) {
		CheckResult result = WorkflowRules.examine(workflow(Map.of(ALIAS, sent)), storedNodes(Map.of(ALIAS, stored)),
				usable);

		assertThat(findings(result.errors())).as("the errors").containsExactly(notUsable(ALIAS));
		assertThat(result.warnings()).as("the warnings").isEmpty();
	}

	/** Core adds no default value to a node, so a field with its default value and no field are different. */
	static Stream<Arguments> nodesWithAChange() {
		String node = operation("");
		return Stream.of(arguments("another connector", node.replace(NOT_USABLE_KEY, "a1b2c3"), node),
				arguments("another method", node, node.replace("POST", "PUT")),
				arguments("another URL", node, node.replace("/objects", "/items")),
				arguments("a new operation", node, operation(", \"operation\": \"createCI\"")),
				arguments("no operation any more", operation(", \"operation\": \"createCI\""), node),
				arguments("a new field with its default value", node, operation(", \"protocol\": \"http\"")),
				arguments("another media type", operation(", \"contentType\": \"text/plain\""),
						operation(", \"contentType\": \"text/html\"")),
				arguments("another type of the node", "{ \"type\": \"request\", \"method\": \"POST\","
						+ " \"url\": \"https://api.example.com/objects\" }", node),
				arguments("another query parameter", operation(", \"request\": { \"query\": { \"state\": \"new\" } }"),
						operation(", \"request\": { \"query\": { \"state\": \"open\" } }")),
				arguments("another header", operation(", \"request\": { \"header\": { \"X-Team\": \"red\" } }"),
						operation(", \"request\": { \"header\": { \"X-Team\": \"blue\" } }")),
				arguments("another key with the name \"name\" in the body", withBody("{ \"name\": \"CI 1\" }"),
						withBody("{ \"name\": \"CI 2\" }")),
				arguments("another number", withBody("1.5"), withBody("1.51")),
				arguments("a text in place of a number", withBody("1"), withBody("\"1\"")),
				arguments("null in place of no key", withBody("{}"), withBody("{ \"team\": null }")),
				arguments("a new key and no old key", withBody("{ \"a\": null }"), withBody("{ \"b\": null }")),
				arguments("a list in another order", withBody("[ 1, 2 ]"), withBody("[ 2, 1 ]")),
				arguments("a longer list", withBody("[ 1 ]"), withBody("[ 1, 1 ]")));
	}

	@Test
	void examineGivesAnErrorWhenTheStoredNodeWithTheSameFieldsHasAnotherAlias() {
		CheckResult result = WorkflowRules.examine(workflow(Map.of("createCI_2", operation(""))),
				storedNodes(Map.of(ALIAS, operation(""))), usable);

		assertThat(findings(result.errors())).as("the errors").containsExactly(notUsable("createCI_2"));
		assertThat(result.warnings()).as("the warnings").isEmpty();
	}

	/**
	 * The OpenCelium user can use the connector of the first 2 nodes, and only the first one has a change. The last stored
	 * node is not sent.
	 */
	@Test
	void examineAsksOnceAndGivesTheErrorOrTheWarningOfEachNodeWhenOneNodeIsNewAndOneIsChangedAndOneIsTheSame() {
		Map<String, String> stored = new LinkedHashMap<>();
		stored.put("getTickets_1", operation("").replace(NOT_USABLE_KEY, USABLE_KEY));
		stored.put("closeTicket_1", operation("").replace(NOT_USABLE_KEY, USABLE_KEY));
		stored.put("createCI_1", operation(""));
		stored.put("updateCI_1", operation(""));
		stored.put("deleteCI_1", operation(""));
		Map<String, String> sent = new LinkedHashMap<>();
		sent.put("getTickets_1", operation("").replace(NOT_USABLE_KEY, USABLE_KEY).replace("POST", "GET"));
		sent.put("closeTicket_1", operation("").replace(NOT_USABLE_KEY, USABLE_KEY));
		sent.put("createCI_1", operation(""));
		sent.put("updateCI_1", operation("").replace("POST", "PUT"));
		sent.put("closeCI_1", operation(""));

		CheckResult result = WorkflowRules.examine(workflow(sent), storedNodes(stored), usable);

		assertThat(findings(result.errors())).as("the errors")
			.containsExactlyInAnyOrder(notUsable("updateCI_1"), notUsable("closeCI_1"));
		assertThat(findings(result.warnings())).as("the warnings").containsExactly(notUsable("createCI_1"));
		assertThat(questions).as("the questions for the usable connectors")
			.containsExactly(Set.of(USABLE_KEY, NOT_USABLE_KEY));
	}

	/**
	 * A correct connector operation with a connector that the OpenCelium user cannot use.
	 *
	 * @param moreFields the JSON text of more fields, with a comma at its start; empty for a node without more fields
	 */
	private static String operation(String moreFields) {
		return "{ \"type\": \"operation\", \"connector\": \"" + NOT_USABLE_KEY
				+ "\", \"method\": \"POST\", \"url\": \"{url}/objects\"" + moreFields + " }";
	}

	/** @param body the JSON text of the body of the request */
	private static String withBody(String body) {
		return operation(", \"request\": { \"body\": " + body + " }");
	}

	/**
	 * A workflow with the nodes, and an order that names each of them 1 time.
	 *
	 * @param nodes the JSON text of each node by alias; the body keeps each digit of its numbers
	 */
	private static WorkflowBody workflow(Map<String, String> nodes) {
		String byAlias = nodes.entrySet().stream()
			.map(node -> "\"" + node.getKey() + "\": " + node.getValue())
			.collect(Collectors.joining(", "));
		String order = nodes.keySet().stream()
			.map(alias -> "{ \"alias\": \"" + alias + "\" }")
			.collect(Collectors.joining(", "));
		String json = "{ \"name\": \"Sync tickets\", \"draft\": { \"nodes\": { " + byAlias + " }, \"order\": [ " + order
				+ " ] } }";
		return WorkflowBody.parse(json.getBytes(UTF_8)).orElseThrow();
	}

	/** The nodes as a read of the database gives them after a save of a workflow with these nodes. */
	private static Map<String, Object> storedNodes(Map<String, String> nodes) {
		Map<?, ?> draft = (Map<?, ?>) workflow(nodes).fields().get("draft");
		Map<String, Object> byAlias = new LinkedHashMap<>();
		((Map<?, ?>) draft.get("nodes")).forEach((alias, node) -> byAlias.put((String) alias,
				StoredJson.fromStored(StoredJson.toStored(node))));
		return byAlias;
	}

	/** The error or the warning of the connector of the node with the alias. */
	private static Tuple notUsable(String alias) {
		return tuple(alias, "/draft/nodes/" + alias + "/connector", "connector-not-usable");
	}

	private static List<Tuple> findings(List<Finding> findings) {
		return findings.stream()
			.map(finding -> tuple(finding.alias(), finding.path(), finding.code().code()))
			.toList();
	}

}
