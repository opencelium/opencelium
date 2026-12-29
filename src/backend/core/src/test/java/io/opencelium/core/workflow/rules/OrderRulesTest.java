package io.opencelium.core.workflow.rules;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.variables.facts.VariableFacts;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.reference.ReferencePath;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * The rules of the order of a workflow. The order names each node 1 time, in 20 levels or less, and the type of a node
 * gives the lists of its entry. The entry of a script has none. An IF, a LOOP and a branch of a Parallel without a node
 * give a warning, and the workflow has no error for them.
 * <p>
 * An error of an entry has the JSON Pointer of the incorrect part in the order, and the alias of the node that the
 * entry names. An entry that names no node of the workflow gives no alias. A node that is not in the order has the
 * error at the node.
 * <p>
 * Each test gives an order and the aliases of the nodes. The text before {@code _} in an alias is the type of its
 * node, and each node is correct, so that the workflow has exactly the errors and the warnings of its order.
 * <p>
 * The start of a run reads a stored order. It gets each entry, or an exception when the stored order is not complete. The
 * nodes of these tests have only a type.
 */
class OrderRulesTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String REQUEST_1 = "{ \"alias\": \"request_1\" }";

	@Test
	void examineGivesNodeNotInOrderForEachNodeWhenNoEntryNamesIt() {
		assertThat(errorsOf("[ " + REQUEST_1 + " ]", "request_1", "request_2", "if_1")).containsExactlyInAnyOrder(
				new Found("request_2", "/draft/nodes/request_2", "node-not-in-order"),
				new Found("if_1", "/draft/nodes/if_1", "node-not-in-order"));
	}

	@Test
	void examineGivesNodeNotInOrderWhenTheOrderIsEmpty() {
		assertThat(errorsOf("[]", "request_1"))
			.containsExactly(new Found("request_1", "/draft/nodes/request_1", "node-not-in-order"));
	}

	/** The first entry of a node is correct, and the second entry in the order of the body has the error. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			in 1 list                | request_1            | /1              | [ { "alias": "request_1" }, { "alias": "request_1" } ]
			in a LOOP and after it   | loop_1 request_1     | /1              | [ { "alias": "loop_1", "body": [ { "alias": "request_1" } ] }, { "alias": "request_1" } ]
			in then and in else      | if_1 request_1       | /0/else/0       | [ { "alias": "if_1", "then": [ { "alias": "request_1" } ], "else": [ { "alias": "request_1" } ] } ]
			in 2 branches            | parallel_1 request_1 | /0/branches/1/0 | [ { "alias": "parallel_1", "branches": [ [ { "alias": "request_1" } ], [ { "alias": "request_1" } ] ] } ]
			""")
	void examineGivesAliasRepeatedAtTheSecondEntryWhenAnAliasOccurs2Times(String form, String aliases, String entry,
			String order) {
		assertThat(errorsOf(order, aliases.split(" ")))
			.containsExactly(new Found("request_1", "/draft/order" + entry + "/alias", "alias-repeated"));
	}

	/** The place in the body gives the second entry, so the fields of an entry can have each sequence. */
	@Test
	void examineGivesAliasRepeatedInThenWhenTheBodyHasElseBeforeThen() {
		assertThat(errorsOf("""
				[ { "else": [ { "alias": "request_1" } ], "then": [ { "alias": "request_1" } ], "alias": "if_1" } ]
				""", "if_1", "request_1"))
			.containsExactly(new Found("request_1", "/draft/order/0/then/0/alias", "alias-repeated"));
	}

	@Test
	void examineGivesAliasRepeatedWhenALoopIsInItsOwnBody() {
		assertThat(errorsOf("""
				[ { "alias": "loop_1", "body": [ { "alias": "loop_1", "body": [ { "alias": "request_1" } ] } ] } ]
				""", "loop_1", "request_1"))
			.containsExactly(new Found("loop_1", "/draft/order/0/body/0/alias", "alias-repeated"));
	}

	/** The second entry of the LOOP is incorrect, but the node in its body is in the order. */
	@Test
	void examineGivesOnlyAliasRepeatedWhenTheSecondEntryOfALoopHoldsAnotherNode() {
		assertThat(errorsOf("""
				[ { "alias": "loop_1", "body": [ { "alias": "request_1" } ] },
				  { "alias": "loop_1", "body": [ { "alias": "request_2" } ] } ]
				""", "loop_1", "request_1", "request_2"))
			.containsExactly(new Found("loop_1", "/draft/order/1/alias", "alias-repeated"));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			in the first list | request_1            | /1              | [ { "alias": "request_1" }, { "alias": "request_9" } ]
			in a branch       | parallel_1 request_1 | /0/branches/1/0 | [ { "alias": "parallel_1", "branches": [ [ { "alias": "request_1" } ], [ { "alias": "request_9" } ] ] } ]
			""")
	void examineGivesAliasUnknownWhenAnEntryNamesNoNode(String form, String aliases, String entry, String order) {
		assertThat(errorsOf(order, aliases.split(" ")))
			.containsExactly(new Found(null, "/draft/order" + entry + "/alias", "alias-unknown"));
	}

	@Test
	void examineGivesAliasUnknownAndNodeNotInOrderWhenAnEntryHasTheAliasWithOtherCapitalLetters() {
		assertThat(errorsOf("[ { \"alias\": \"Request_1\" } ]", "request_1")).containsExactlyInAnyOrder(
				new Found(null, "/draft/order/0/alias", "alias-unknown"),
				new Found("request_1", "/draft/nodes/request_1", "node-not-in-order"));
	}

	/** Without its node, an entry has no type, so its lists have no error. The node in its list is in the order. */
	@Test
	void examineGivesOnlyAliasUnknownWhenAnEntryWithoutANodeHoldsANode() {
		assertThat(errorsOf("[ { \"alias\": \"loop_9\", \"body\": [ " + REQUEST_1 + " ] } ]", "request_1"))
			.containsExactly(new Found(null, "/draft/order/0/alias", "alias-unknown"));
	}

	/** Core cannot compare an entry with a type that it does not have, but it finds the nodes that the entry holds. */
	@Test
	void examineGivesNoErrorOfTheEntryWhenCoreHasNoSuchNodeType() {
		assertThat(errorsOf("[ { \"alias\": \"jump_1\", \"then\": [ " + REQUEST_1 + " ] } ]", "jump_1", "request_1",
				"request_2"))
			.containsExactlyInAnyOrder(new Found("jump_1", "/draft/nodes/jump_1/type", "invalid-value"),
					new Found("request_2", "/draft/nodes/request_2", "node-not-in-order"));
	}

	/** Each entry has the lists of its type, and 1 more field. */
	@ParameterizedTest(name = "{1} in {0}")
	@CsvSource(delimiter = '|', textBlock = """
			operation_1 | body     | { "alias": "operation_1", "body": [] }
			request_1   | then     | { "alias": "request_1", "then": [] }
			request_1   | colour   | { "alias": "request_1", "colour": "red" }
			if_1        | body     | { "alias": "if_1", "then": [], "else": [], "body": [] }
			if_1        | branches | { "alias": "if_1", "then": [], "else": [], "branches": [ [], [] ] }
			loop_1      | then     | { "alias": "loop_1", "body": [], "then": [] }
			loop_1      | else     | { "alias": "loop_1", "body": [], "else": [] }
			parallel_1  | body     | { "alias": "parallel_1", "branches": [ [], [] ], "body": [] }
			script_1    | body     | { "alias": "script_1", "body": [] }
			script_1    | then     | { "alias": "script_1", "then": [] }
			script_1    | branches | { "alias": "script_1", "branches": [ [], [] ] }
			script_1    | inputs   | { "alias": "script_1", "inputs": {} }
			""")
	void examineGivesUnknownFieldWhenAnEntryHasAFieldThatItsTypeDoesNotHave(String alias, String field, String entry) {
		assertThat(errorsOf("[ " + entry + " ]", alias))
			.containsExactly(new Found(alias, "/draft/order/0/" + field, "unknown-field"));
	}

	/** The name of the list is incorrect, but the node in the list is in the order. */
	@Test
	void examineGivesTheErrorsOfThe2ListsWhenALoopHasThenAndNoBody() {
		assertThat(errorsOf("[ { \"alias\": \"loop_1\", \"then\": [ " + REQUEST_1 + " ] } ]", "loop_1", "request_1"))
			.containsExactlyInAnyOrder(new Found("loop_1", "/draft/order/0/then", "unknown-field"),
					new Found("loop_1", "/draft/order/0/body", "missing-field"));
	}

	@ParameterizedTest(name = "{0} without {1}")
	@CsvSource(delimiter = '|', textBlock = """
			if_1       | then     | { "alias": "if_1", "else": [] }
			if_1       | else     | { "alias": "if_1", "then": [] }
			loop_1     | body     | { "alias": "loop_1" }
			parallel_1 | branches | { "alias": "parallel_1" }
			""")
	void examineGivesMissingFieldWhenAnEntryDoesNotHaveAListOfItsType(String alias, String field, String entry) {
		assertThat(errorsOf("[ " + entry + " ]", alias))
			.containsExactly(new Found(alias, "/draft/order/0/" + field, "missing-field"));
	}

	@ParameterizedTest(name = "{0}: {2}")
	@CsvSource(delimiter = '|', textBlock = """
			if_1       | then       | { "alias": "if_1", "then": {}, "else": [] }
			if_1       | else       | { "alias": "if_1", "then": [], "else": null }
			loop_1     | body       | { "alias": "loop_1", "body": "all" }
			parallel_1 | branches   | { "alias": "parallel_1", "branches": 2 }
			parallel_1 | branches/1 | { "alias": "parallel_1", "branches": [ [], {} ] }
			parallel_1 | branches/0 | { "alias": "parallel_1", "branches": [ null, [] ] }
			""")
	void examineGivesWrongTypeWhenAListOfAnEntryIsNoList(String alias, String field, String entry) {
		assertThat(errorsOf("[ " + entry + " ]", alias))
			.containsExactly(new Found(alias, "/draft/order/0/" + field, "wrong-type"));
	}

	@Test
	void examineGivesOutsideLimitsOnlyWhenAParallelHasLessThan2Branches() {
		Found error = new Found("parallel_1", "/draft/order/0/branches", "outside-limits");

		assertThat(errorsOf("[ { \"alias\": \"parallel_1\", \"branches\": [] } ]", "parallel_1"))
			.containsExactly(error);
		assertThat(errorsOf("[ { \"alias\": \"parallel_1\", \"branches\": [ [ " + REQUEST_1 + " ] ] } ]", "parallel_1",
				"request_1")).containsExactly(error);
		assertThat(errorsOf("[ { \"alias\": \"parallel_1\", \"branches\": [ [], [] ] } ]", "parallel_1")).isEmpty();
		assertThat(errorsOf("[ { \"alias\": \"parallel_1\", \"branches\": [ [], [], [] ] } ]", "parallel_1")).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"request_1\"", "5", "[]", "[ { \"alias\": \"request_1\" } ]", "null" })
	void examineGivesWrongTypeWhenAnEntryIsNoJsonObject(String entry) {
		assertThat(errorsOf("[ " + REQUEST_1 + ", " + entry + " ]", "request_1"))
			.containsExactly(new Found(null, "/draft/order/1", "wrong-type"));
	}

	@Test
	void examineGivesMissingFieldWhenAnEntryHasNoAlias() {
		assertThat(errorsOf("[ " + REQUEST_1 + ", {} ]", "request_1"))
			.containsExactly(new Found(null, "/draft/order/1/alias", "missing-field"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "5", "null", "[ \"request_1\" ]", "{}" })
	void examineGivesWrongTypeWhenTheAliasOfAnEntryIsNoText(String alias) {
		assertThat(errorsOf("[ " + REQUEST_1 + ", { \"alias\": " + alias + " } ]", "request_1"))
			.containsExactly(new Found(null, "/draft/order/1/alias", "wrong-type"));
	}

	/**
	 * The entries of the order are the first level, and the entries in a list of an entry are 1 level more. The
	 * request is in the last level. The error is at the list below level 20, with the alias of the entry of level 20
	 * that has this list. The levels below that list give no more errors.
	 */
	@ParameterizedTest(name = "{0} {1}")
	@CsvSource(delimiter = '|', textBlock = """
			loop     | /body       | "body": [ NEXT ]
			if       | /then       | "then": [ NEXT ], "else": []
			if       | /else       | "then": [], "else": [ NEXT ]
			parallel | /branches/1 | "branches": [ [], [ NEXT ] ]
			""")
	void examineGivesOrderTooDeepWhenTheOrderHasMoreThan20Levels(String type, String list, String lists) {
		Found error = new Found(type + "_20", "/draft/order" + ("/0" + list).repeat(20), "order-too-deep");

		assertThat(errorsOfLevels(20, type, lists)).isEmpty();
		assertThat(errorsOfLevels(21, type, lists)).containsExactly(error);
		assertThat(errorsOfLevels(25, type, lists)).containsExactly(error);
	}

	@Test
	void examineGivesEachErrorWhenEntriesInDifferentListsAreIncorrect() {
		assertThat(errorsOf("""
				[ { "alias": "request_9" },
				  { "alias": "loop_1", "body": [
				    { "alias": "request_1", "colour": "red" },
				    { "alias": "if_1", "then": [ { "alias": "loop_1", "body": [] } ] } ] } ]
				""", "loop_1", "if_1", "request_1", "request_2"))
			.containsExactlyInAnyOrder(new Found(null, "/draft/order/0/alias", "alias-unknown"),
					new Found("request_1", "/draft/order/1/body/0/colour", "unknown-field"),
					new Found("if_1", "/draft/order/1/body/1/else", "missing-field"),
					new Found("loop_1", "/draft/order/1/body/1/then/0/alias", "alias-repeated"),
					new Found("request_2", "/draft/nodes/request_2", "node-not-in-order"));
	}

	@Test
	void examineGivesBlockEmptyAndNoErrorWhenALoopHoldsNoNode() {
		CheckResult result = examine("""
				[ { "alias": "loop_1", "body": [ { "alias": "request_1" } ] }, { "alias": "loop_2", "body": [] } ]
				""", "loop_1", "loop_2", "request_1");

		assertThat(result.errors()).isEmpty();
		assertThat(found(result.warnings())).containsExactly(new Found("loop_2", "/draft/order/1", "block-empty"));
	}

	/** An IF often has nothing to do on 1 side, so only an IF without a node on its 2 sides gets the warning. */
	@Test
	void examineGivesBlockEmptyWhenAnIfHoldsNoNodeInThenAndInElse() {
		CheckResult result = examine("""
				[ { "alias": "if_1", "then": [ { "alias": "request_1" } ], "else": [] },
				  { "alias": "if_2", "then": [], "else": [ { "alias": "request_2" } ] },
				  { "alias": "if_3", "then": [], "else": [] } ]
				""", "if_1", "if_2", "if_3", "request_1", "request_2");

		assertThat(result.errors()).isEmpty();
		assertThat(found(result.warnings())).containsExactly(new Found("if_3", "/draft/order/2", "block-empty"));
	}

	@Test
	void examineGivesBlockEmptyForEachBranchWhenABranchOfAParallelHoldsNoNode() {
		CheckResult result = examine("""
				[ { "alias": "parallel_1", "branches": [ [], [ { "alias": "request_1" } ], [] ] } ]
				""", "parallel_1", "request_1");

		assertThat(result.errors()).isEmpty();
		assertThat(found(result.warnings())).containsExactlyInAnyOrder(
				new Found("parallel_1", "/draft/order/0/branches/0", "block-empty"),
				new Found("parallel_1", "/draft/order/0/branches/2", "block-empty"));
	}

	/** The outer LOOP holds the IF, and the IF holds the inner LOOP, so only the inner LOOP is empty. */
	@Test
	void examineGivesBlockEmptyOnlyForTheInnerLoopWhenEmptyBlocksAreInOtherBlocks() {
		CheckResult result = examine("""
				[ { "alias": "loop_1", "body": [
				    { "alias": "if_1", "then": [], "else": [ { "alias": "loop_2", "body": [] } ] } ] } ]
				""", "loop_1", "if_1", "loop_2");

		assertThat(result.errors()).isEmpty();
		assertThat(found(result.warnings()))
			.containsExactly(new Found("loop_2", "/draft/order/0/body/0/else/0", "block-empty"));
	}

	/** The read of a stored workflow gives its warnings with this examination, and a check gives the same ones. */
	@Test
	void warningsOfGivesTheWarningsOfTheExaminationWhenBlocksHoldNoNode() {
		WorkflowBody body = bodyOf("""
				[ { "alias": "loop_1", "body": [] }, { "alias": "if_1", "then": [], "else": [] },
				  { "alias": "parallel_1", "branches": [ [ { "alias": "request_1" } ], [] ] } ]
				""", "loop_1", "if_1", "parallel_1", "request_1");

		CheckResult result = WorkflowRules.warningsOf(body);

		assertThat(result.errors()).isEmpty();
		assertThat(found(result.warnings())).containsExactly(new Found("loop_1", "/draft/order/0", "block-empty"),
				new Found("if_1", "/draft/order/1", "block-empty"),
				new Found("parallel_1", "/draft/order/2/branches/1", "block-empty"));
		assertThat(WorkflowRules.examine(body).warnings()).as("the warnings of the check").isEqualTo(result.warnings());
	}

	@Test
	void warningsOfGivesNoWarningWhenEachBlockHoldsANode() {
		CheckResult result = WorkflowRules.warningsOf(bodyOf("""
				[ { "alias": "loop_1", "body": [ { "alias": "request_1" } ] } ]
				""", "loop_1", "request_1"));

		assertThat(result.errors()).isEmpty();
		assertThat(result.warnings()).isEmpty();
	}

	/** The error of the list is sufficient. The IF has 1 empty list, and its other list is missing. */
	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', textBlock = """
			loop_1     | { "alias": "loop_1" }
			loop_1     | { "alias": "loop_1", "body": {} }
			if_1       | { "alias": "if_1", "then": [] }
			parallel_1 | { "alias": "parallel_1", "branches": {} }
			""")
	void examineGivesNoWarningWhenAListOfABlockIsMissingOrIsNoList(String alias, String entry) {
		CheckResult result = examine("[ " + entry + " ]", alias);

		assertThat(result.errors()).hasSize(1);
		assertThat(result.warnings()).isEmpty();
	}

	/** Core cannot compare the order with such nodes, so the only error is the error of the nodes. */
	@Test
	void examineGivesOnlyTheErrorOfTheNodesWhenTheNodesAreAList() {
		CheckResult result = WorkflowRules.examine(WorkflowBody.parse("""
				{ "name": "Sync tickets", "draft": { "nodes": [ {} ], "order": [ { "alias": "request_1" } ] } }
				""".getBytes(UTF_8)).orElseThrow());

		assertThat(found(result.errors())).containsExactly(new Found(null, "/draft/nodes", "wrong-type"));
		assertThat(result.warnings()).isEmpty();
	}

	/** The key can be very long, and each error of the entry would repeat it. */
	@Test
	void examineGivesNoAliasInTheOrderWhenTheKeyOfTheNodeIsNoCorrectAlias() {
		String key = "a".repeat(101) + "_1";
		CheckResult result = WorkflowRules.examine(WorkflowBody.parse("""
				{ "name": "Sync tickets", "draft": {
				  "nodes": { "KEY": { "type": "loop", "items": "{#webhook.body.$.tickets[*]}" } },
				  "order": [ { "alias": "KEY", "body": [], "colour": "red" } ] } }
				""".replace("KEY", key).getBytes(UTF_8)).orElseThrow());

		assertThat(found(result.errors())).containsExactlyInAnyOrder(
				new Found(key, "/draft/nodes/" + key, "invalid-alias"),
				new Found(null, "/draft/order/0/colour", "unknown-field"));
		assertThat(found(result.warnings())).containsExactly(new Found(null, "/draft/order/0", "block-empty"));
	}

	/** The errors and the warnings have 1 limit each: 100 errors leave space for 100 warnings. */
	@ParameterizedTest(name = "{0} warnings")
	@CsvSource({ "99, 99", "100, 100", "101, 100" })
	void examineGives100WarningsOrLessWhenEachLoopIsEmptyAndHasAnError(int loops, int findings) {
		String[] aliases = IntStream.range(0, loops).mapToObj(i -> "loop_" + i).toArray(String[]::new);
		String order = Arrays.stream(aliases)
			.map(alias -> "{ \"alias\": \"" + alias + "\", \"body\": [], \"colour\": \"red\" }")
			.collect(Collectors.joining(", ", "[ ", " ]"));

		CheckResult result = examine(order, aliases);

		assertThat(found(result.errors())).hasSize(findings).allMatch(error -> error.code().equals("unknown-field"));
		assertThat(found(result.warnings())).hasSize(findings)
			.allMatch(warning -> warning.code().equals("block-empty"));
	}

	/**
	 * An empty block does no harm in a run, so many of them must not hide that a run cannot use a connector or a global
	 * variable. The save gets the stored nodes without a change, so it gives a warning and no error for the 2 nodes.
	 */
	@Test
	void examineAndWarningsOfKeepTheWarningOfTheConnectorAndTheVariableWhenMoreBlocksThanTheLimitAreEmpty() {
		Map<String, String> nodes = new LinkedHashMap<>();
		IntStream.range(0, 101).forEach(i -> nodes.put("loop_" + i, nodeOfType("loop")));
		nodes.put("operation_1", nodeOfType("operation"));
		nodes.put("request_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/{#global.team}" }
				""");
		WorkflowBody workflow = WorkflowBody.parse(WorkflowFixture.withNodes(nodes).toString().getBytes(UTF_8))
			.orElseThrow();
		UnaryOperator<Set<String>> noConnector = _ -> Set.of();
		BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> noVariable = (pathsByName,
				_) -> Map.of("team", new VariableFacts(false, false, false, Set.of()));

		CheckResult save = WorkflowRules.examine(workflow, nodesOf(workflow), noConnector, noVariable);
		CheckResult read = WorkflowRules.warningsOf(workflow, noConnector, noVariable);

		for (CheckResult result : List.of(save, read)) {
			assertThat(found(result.errors())).as("the errors of the save, and then of the read").isEmpty();
			assertThat(found(result.warnings())).as("the warnings of the save, and then of the read")
				.hasSize(100)
				.contains(new Found("operation_1", "/draft/nodes/operation_1/connector", "connector-not-usable"),
						new Found("request_1", "/draft/nodes/request_1/url", "global-variable-not-usable"))
				.filteredOn(warning -> warning.code().equals("block-empty"))
				.hasSize(98);
		}
	}

	/**
	 * The JSON Pointers of the errors and the warnings have 1 limit of 1,000,000 characters together, and the errors
	 * come first. Each error here has a JSON Pointer of a little more than 40,000 characters, so 25 errors go over the
	 * limit and no warning has space.
	 */
	@Test
	void examineGivesNoWarningWhenThePathsOfTheErrorsAreAtTheLimit() {
		String longField = "a".repeat(40_000);
		String[] aliases = IntStream.range(0, 30).mapToObj(i -> "loop_" + i).toArray(String[]::new);
		String order = Arrays.stream(aliases)
			.map(alias -> "{ \"alias\": \"" + alias + "\", \"body\": [], \"" + longField + "\": 1 }")
			.collect(Collectors.joining(", ", "[ ", " ]"));

		CheckResult result = examine(order, aliases);

		assertThat(result.errors()).hasSize(25);
		assertThat(result.warnings()).isEmpty();
	}

	/** A stored workflow whose nodes and order do not belong together, for example after a manual change of the database. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			an unknown node type            | webhook   | [ { "alias": "first" }, { "alias": "second" } ]
			an unknown type with a list     | webhook   | [ { "alias": "first", "body": [ { "alias": "second" } ] } ]
			a node that is not in the order | request   | [ { "alias": "first" } ]
			a node 2 times in the order     | request   | [ { "alias": "first" }, { "alias": "second" }, { "alias": "first" } ]
			an entry of an unknown node     | request   | [ { "alias": "first" }, { "alias": "second" }, { "alias": "third" } ]
			""")
	void orderOfRefusesTheStoredWorkflowWhenTheOrderDoesNotNameEachNode1Time(String form, String typeOfFirst,
			String order) {
		Map<String, Object> nodes = Map.of("first", Map.of("type", typeOfFirst), "second", Map.of("type", "request"));
		List<?> stored = JSON.readValue(order, List.class);

		assertThatExceptionOfType(IllegalStateException.class).isThrownBy(() -> WorkflowRules.orderOf(nodes, stored));
	}

	/** Each list holds only a script, so a script is a node in its block and the block is not empty. */
	@Test
	void examineGivesNoErrorAndNoWarningWhenAScriptIsInEachListOfTheOrder() {
		CheckResult result = examine("""
				[ { "alias": "script_1" },
				  { "alias": "loop_1", "body": [ { "alias": "script_2" } ] },
				  { "alias": "if_1", "then": [ { "alias": "script_3" } ], "else": [ { "alias": "script_4" } ] },
				  { "alias": "parallel_1", "branches": [ [ { "alias": "script_5" } ], [ { "alias": "script_6" } ] ] } ]
				""", "script_1", "script_2", "script_3", "script_4", "script_5", "script_6", "loop_1", "if_1", "parallel_1");

		assertThat(found(result.errors())).as("the errors").isEmpty();
		assertThat(found(result.warnings())).as("the warnings").isEmpty();
	}

	/** A run tells a script from a node that sends a request by the kind of its entry. */
	@Test
	void orderOfGivesTheEntryOfAScriptWhenAStoredNodeIsAScript() {
		Map<String, Object> nodes = Map.of("script_1", Map.of("type", "script"), "loop_1", Map.of("type", "loop"),
				"script_2", Map.of("type", "script"), "request_1", Map.of("type", "request"));

		List<OrderEntry> order = WorkflowRules.orderOf(nodes,
				List.of(Map.of("alias", "script_1"), Map.of("alias", "loop_1", "body",
						List.of(Map.of("alias", "script_2"), Map.of("alias", "request_1")))));

		assertThat(order).containsExactly(new OrderEntry.Script("script_1"), new OrderEntry.Loop("loop_1",
				List.of(new OrderEntry.Script("script_2"), new OrderEntry.Step("request_1"))));
	}

	@Test
	void orderOfGivesEachEntryWhenTheOrderNamesEachNode1Time() {
		Map<String, Object> nodes = Map.of("loop_1", Map.of("type", "loop"), "request_1", Map.of("type", "request"));

		List<OrderEntry> order = WorkflowRules.orderOf(nodes,
				List.of(Map.of("alias", "loop_1", "body", List.of(Map.of("alias", "request_1")))));

		assertThat(order)
			.containsExactly(new OrderEntry.Loop("loop_1", List.of(new OrderEntry.Step("request_1"))));
	}

	/**
	 * The errors of a correct workflow whose entries are in the number of levels: 1 block in each level, and a request
	 * in the last level.
	 *
	 * @param lists the lists of the entry of each block, with {@code NEXT} at the place of the next entry
	 */
	private static List<Found> errorsOfLevels(int levels, String type, String lists) {
		String entry = REQUEST_1;
		for (int level = levels - 1; level >= 1; level--) {
			entry = "{ \"alias\": \"" + type + "_" + level + "\", " + lists.replace("NEXT", entry) + " }";
		}
		String[] aliases = IntStream.range(0, levels)
			.mapToObj(level -> level == 0 ? "request_1" : type + "_" + level)
			.toArray(String[]::new);
		return errorsOf("[ " + entry + " ]", aliases);
	}

	private static List<Found> errorsOf(String order, String... aliases) {
		return found(examine(order, aliases).errors());
	}

	/** @param aliases the aliases of the nodes, each with the type of its node before {@code _} */
	private static CheckResult examine(String order, String... aliases) {
		return WorkflowRules.examine(bodyOf(order, aliases));
	}

	/** @param aliases the aliases of the nodes, each with the type of its node before {@code _} */
	private static WorkflowBody bodyOf(String order, String... aliases) {
		String nodes = Arrays.stream(aliases)
			.map(alias -> "\"" + alias + "\": " + nodeOfType(alias.substring(0, alias.indexOf('_'))))
			.collect(Collectors.joining(", ", "{ ", " }"));
		String workflow = "{ \"name\": \"Sync tickets\", \"draft\": { \"nodes\": " + nodes + ", \"order\": " + order
				+ " } }";
		return WorkflowBody.parse(workflow.getBytes(UTF_8)).orElseThrow();
	}

	@SuppressWarnings("unchecked")
	private static Map<String, ?> nodesOf(WorkflowBody workflow) {
		return (Map<String, ?>) ((Map<String, ?>) workflow.fields().get("draft")).get("nodes");
	}

	/** A node with the necessary fields of its type. A type that core does not have gives no field. */
	private static String nodeOfType(String type) {
		String fields = switch (type) {
			case "operation" -> ", \"connector\": \"6f1c2a\", \"method\": \"GET\", \"url\": \"{url}/tickets\"";
			case "request" -> ", \"method\": \"GET\", \"url\": \"https://api.example.com/tickets\"";
			case "if" -> ", \"condition\": \"{#webhook.body.$.state} == 'open'\"";
			case "loop" -> ", \"items\": \"{#webhook.body.$.tickets[*]}\"";
			case "script" -> ", \"code\": \"return 5;\"";
			default -> "";
		};
		return "{ \"type\": \"" + type + "\"" + fields + " }";
	}

	private static List<Found> found(List<Finding> findings) {
		return findings.stream()
			.map(finding -> new Found(finding.alias(), finding.path(), finding.code().code()))
			.toList();
	}

	/** An error or a warning with the text of its code, as a response gives it. */
	private record Found(String alias, String path, String code) {

	}

}
