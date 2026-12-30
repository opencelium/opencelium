package io.opencelium.core.workflow.rules;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

class NodeTimeLimitRulesTest {

	private static final String FIELD = "/draft/nodes/createCI_1/timeoutSeconds";

	@ParameterizedTest(name = "{1} in the node type {0}")
	@CsvSource({ "operation, 1", "operation, 120", "operation, 300", "request, 1", "request, 120", "request, 300" })
	void examineGivesNoErrorWhenANodeWithARequestHasATimeLimitOf1To300(String type, String timeoutSeconds) {
		assertThat(errorsOf(Map.of("createCI_1", createCI(type, timeoutSeconds)))).isEmpty();
	}

	/// 4294967297 is 1 when a reader keeps only its lower 32 bits.
	@ParameterizedTest(name = "{1} in the node type {0}")
	@CsvSource({ "operation, 0", "operation, 301", "operation, -1", "operation, 4294967297", "request, 0",
			"request, 301" })
	void examineGivesOutsideLimitsWhenTheTimeLimitIsNot1To300(String type, String timeoutSeconds) {
		assertThat(errorsOf(Map.of("createCI_1", createCI(type, timeoutSeconds))))
			.containsExactly(new Found("createCI_1", FIELD, "outside-limits"));
	}

	/// A run reads no reference and no expression in this field.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "true", "2.5", "\"30\"", "[ 30 ]", "\"{#global.seconds}\"",
			"{ \"$oc_expr\": \"30\" }", "{ \"$oc_script\": { \"code\": \"return 30;\" } }" })
	void examineGivesWrongTypeWhenTheTimeLimitIsNoWholeNumber(String timeoutSeconds) {
		assertThat(errorsOf(Map.of("createCI_1", createCI("operation", timeoutSeconds))))
			.containsExactly(new Found("createCI_1", FIELD, "wrong-type"));
		assertThat(errorsOf(Map.of("createCI_1", createCI("request", timeoutSeconds))))
			.containsExactly(new Found("createCI_1", FIELD, "wrong-type"));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			script_1   | {"type":"script","timeoutSeconds":120,"code":"return 5;"}
			if_1       | {"type":"if","timeoutSeconds":120,"condition":"1 == 1"}
			loop_1     | {"type":"loop","timeoutSeconds":120,"items":"{#webhook.body.$.tickets[*]}"}
			parallel_1 | {"type":"parallel","timeoutSeconds":120}
			""", quoteCharacter = '`')
	void examineGivesUnknownFieldOnlyAtTheOtherNodeWhenANodeWithoutARequestHasATimeLimit(String alias, String node) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("createCI_1", createCI("operation", "120"));
		nodes.put(alias, node);

		assertThat(errorsOf(nodes))
			.containsExactly(new Found(alias, "/draft/nodes/" + alias + "/timeoutSeconds", "unknown-field"));
	}

	private static String createCI(String type, String timeoutSeconds) {
		String connector = type.equals("operation") ? "\"connector\": \"6f1c2a\", " : "";
		return "{ \"type\": \"" + type + "\", " + connector + "\"timeoutSeconds\": " + timeoutSeconds
				+ ", \"method\": \"POST\", \"url\": \"https://cmdb.example.com/objects\" }";
	}

	private static List<Found> errorsOf(Map<String, String> nodes) {
		String workflow = WorkflowFixture.withNodes(nodes).toString();
		return WorkflowRules.examine(WorkflowBody.parse(workflow.getBytes(UTF_8)).orElseThrow())
			.errors()
			.stream()
			.map(error -> new Found(error.alias(), error.path(), error.code().code()))
			.toList();
	}

	private record Found(String alias, String path, String code) {

	}

}
