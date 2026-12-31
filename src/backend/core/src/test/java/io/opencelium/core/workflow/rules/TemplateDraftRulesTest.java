package io.opencelium.core.workflow.rules;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeScriptEngine;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class TemplateDraftRulesTest {

	private static final ScriptEngine EACH_CODE_CORRECT = FakeScriptEngine.thatGives(new ScriptCheck.Correct());

	/// The connectors, the item `team` and the 2 global variables are only names: the draft has no other data of them.
	@Test
	void examineGivesNoErrorAndTheNamesOfTheGlobalVariablesWhenTheDraftHasOnlyNamesOfOtherResources() {
		ObjectNode workflow = WorkflowFixture.withEachNodeType("ticketSystem", "connector_1");
		WorkflowFixture.setRequestBody(workflow, "createCI_1", """
				{ "team": { "$oc_expr": "{team} orElse {#global.defaultTeam}" }, "limit": "{#global.apiLimit}",
				  "other": "{#global.defaultTeam}" }
				""");

		CheckResult result = examine(workflow, EACH_CODE_CORRECT);

		assertThat(result.errors()).as("the errors").isEmpty();
		assertThat(result.globalVariables()).as("the names of the global variables")
			.containsExactlyInAnyOrder("apiLimit", "defaultTeam");
	}

	@ParameterizedTest(name = "{2} at {1}")
	@MethodSource("incorrectWorkflows")
	void examineGivesTheErrorOfASaveWhenTheDraftIsIncorrect(ObjectNode workflow, String path, String code) {
		CheckResult result = examine(workflow, EACH_CODE_CORRECT);

		assertThat(result.errors()).extracting(Finding::path, error -> error.code().code())
			.containsExactly(tuple(path, code));
	}

	/// 1 incorrect workflow for each group of rules of a save that needs no other resource.
	static Stream<Arguments> incorrectWorkflows() {
		String request = "{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"https://api.example.com/tickets\" }";
		Map<String, String> twoRequests = new LinkedHashMap<>();
		twoRequests.put("request_1", request);
		twoRequests.put("request_2", request);
		ObjectNode withoutAnEntry = WorkflowFixture.withNodes(twoRequests);
		((ArrayNode) withoutAnEntry.at("/draft/order")).remove(1);
		ObjectNode readsALaterNode = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(readsALaterNode, "getTickets_1", "\"{#sendReport_1.rs.body.$.id}\"");
		return Stream.of(
				arguments(WorkflowFixture.withNode("request_1", "{ \"type\": \"request\", \"method\": \"GET\" }"),
						"/draft/nodes/request_1/url", "missing-field"),
				arguments(withoutAnEntry, "/draft/nodes/request_2", "node-not-in-order"),
				arguments(readsALaterNode, "/draft/nodes/getTickets_1/request/body", "reference-not-before"),
				arguments(WorkflowFixture.withNode("if_1", """
						{ "type": "if", "condition": "{#webhook.body.$.limit} = 5" }
						"""), "/draft/nodes/if_1/condition", "invalid-expression"),
				arguments(WorkflowFixture.withNode("request_1", request.replace("/tickets", "/tickets/:id")),
						"/draft/nodes/request_1/url", "url-parameter-mismatch"));
	}

	@Test
	void examineGivesTheSyntaxErrorWhenTheScriptEngineRefusesTheCode() {
		ObjectNode workflow = WorkflowFixture.withNode("script_1", """
				{ "type": "script", "code": "const y = ;" }
				""");

		CheckResult result = examine(workflow,
				FakeScriptEngine.thatGives(new ScriptCheck.Incorrect("unexpected token in expression: ';'", 1)));

		assertThat(result.errors()).extracting(Finding::alias, Finding::path, error -> error.code().code())
			.containsExactly(tuple("script_1", "/draft/nodes/script_1/code", "script-syntax"));
	}

	private static CheckResult examine(ObjectNode workflow, ScriptEngine scriptEngine) {
		return TemplateDraftRules.examine(WorkflowRequests.fieldsOf(workflow.get("draft").toString()),
				Optional.of(scriptEngine));
	}

}
