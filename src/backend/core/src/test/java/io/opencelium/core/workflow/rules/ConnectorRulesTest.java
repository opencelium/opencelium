package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The question of the rules for the connectors that an OpenCelium user can use. The rules ask 1 time for the connector
 * keys of all nodes, because each question is a query of the database. They do not ask when the answer changes nothing:
 * for a workflow without a readable connector key, and when no more error has space in the result.
 */
class ConnectorRulesTest {

	private static final String NOT_USABLE = "connector-not-usable";

	private static final String USABLE_KEY = "6f1c2a";

	private static final String OTHER_KEY = "8b20d4";

	/** Stands for the JSON escape of half of a surrogate pair, which only the JSON text of a workflow can hold. */
	private static final String HALF = "HALF";

	/** The connector keys of each question, in the order of the questions. */
	private final List<Set<String>> questions = new ArrayList<>();

	private final UnaryOperator<Set<String>> usable = keys -> {
		questions.add(keys);
		return Set.of(USABLE_KEY);
	};

	@Test
	void examineAsksOnceForAllKeysAndGivesTheErrorOfEachNodeWhenNodesHaveTheSameConnector() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation(quoted(USABLE_KEY)));
		nodes.put("createCI_1", operation(quoted(OTHER_KEY)));
		nodes.put("updateTicket_1", operation(quoted(USABLE_KEY)));
		nodes.put("deleteCI_1", operation(quoted(OTHER_KEY)));

		CheckResult result = WorkflowRules.examine(body(WorkflowFixture.withNodes(nodes).toString()), usable);

		assertThat(questions).containsExactly(Set.of(USABLE_KEY, OTHER_KEY));
		assertThat(result.errors()).extracting(Finding::path, error -> error.code().code())
			.containsExactly(tuple("/draft/nodes/createCI_1/connector", NOT_USABLE),
					tuple("/draft/nodes/deleteCI_1/connector", NOT_USABLE));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("workflowsWithoutAQuestion")
	void examineAsksNothingAndGivesNoErrorOfAConnectorWhenTheAnswerChangesNothing(String form, ObjectNode workflow,
			int errors) {
		String json = workflow.toString().replace(HALF, "\\ud800");

		CheckResult result = WorkflowRules.examine(body(json), usable);

		assertThat(questions).as("the questions").isEmpty();
		assertThat(result.errors()).hasSize(errors)
			.noneMatch(error -> error.code().code().equals(NOT_USABLE));
	}

	static Stream<Arguments> workflowsWithoutAQuestion() {
		Map<String, String> incorrect = new LinkedHashMap<>();
		for (int i = 0; i < 101; i++) {
			incorrect.put("getTickets_" + i, operation(quoted(OTHER_KEY)).replace("\"GET\"", "5"));
		}
		String tooDeep = operation(quoted(OTHER_KEY)).replace("{}",
				"{ \"body\": " + "[".repeat(97) + "]".repeat(97) + " }");
		return Stream.of(
				arguments("no connector operation", WorkflowFixture.withNode("request_1",
						"{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"https://api.example.com\" }"), 0),
				arguments("a number as the connector key", WorkflowFixture.withNode("getTickets_1", operation("5")), 1),
				arguments("half of a surrogate pair in the connector key",
						WorkflowFixture.withNode("getTickets_1", operation(quoted(HALF))), 1),
				arguments("101 errors before the connectors", WorkflowFixture.withNodes(incorrect), 100),
				arguments("too many levels", WorkflowFixture.withNode("getTickets_1", tooDeep), 1));
	}

	/** The rules find 99 errors before the 2 connectors, so only 1 of the connectors has space. */
	@Test
	void examineGives100ErrorsWhenTheErrorsOfTheConnectorsAreAboveTheLimitTogetherWithTheOthers() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation(quoted(OTHER_KEY)));
		nodes.put("createCI_1", operation(quoted(OTHER_KEY)));
		for (int i = 0; i < 99; i++) {
			nodes.put("request_" + i, "{ \"type\": \"request\", \"method\": \"GET\" }");
		}

		CheckResult result = WorkflowRules.examine(body(WorkflowFixture.withNodes(nodes).toString()), usable);

		assertThat(result.errors()).hasSize(100)
			.filteredOn(error -> error.code().code().equals(NOT_USABLE))
			.hasSize(1);
	}

	/** @param connector the JSON text of the connector key */
	private static String operation(String connector) {
		return "{ \"type\": \"operation\", \"connector\": " + connector
				+ ", \"method\": \"GET\", \"url\": \"{url}/tickets\", \"request\": {} }";
	}

	private static String quoted(String key) {
		return "\"" + key + "\"";
	}

	private static WorkflowBody body(String workflow) {
		return WorkflowBody.parse(workflow.getBytes(UTF_8)).orElseThrow();
	}

}
