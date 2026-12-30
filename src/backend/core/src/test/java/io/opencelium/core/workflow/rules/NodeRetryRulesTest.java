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

class NodeRetryRulesTest {

	private static final String FIELD = "/draft/nodes/createCI_1/retry";

	private static final String CORRECT = "{ \"maxAttempts\": 3, \"delaySeconds\": 5 }";

	@ParameterizedTest(name = "{1} tries and {2} seconds in the node type {0}")
	@CsvSource({ "operation, 2, 1", "operation, 10, 300", "request, 2, 1", "request, 10, 300" })
	void examineGivesNoErrorWhenANodeWithARequestHas2To10TriesAndADelayOf1To300(String type, String maxAttempts,
			String delaySeconds) {
		assertThat(errorsOf(Map.of("createCI_1", createCI(type, "GET", retryOf(maxAttempts, delaySeconds))))).isEmpty();
	}

	/// 4294967298 is 2 when a reader keeps only its lower 32 bits.
	@ParameterizedTest(name = "{1} tries and {2} seconds in the node type {0}")
	@CsvSource({ "operation, 11, 5, maxAttempts", "operation, 1, 5, maxAttempts", "operation, -3, 5, maxAttempts",
			"operation, 4294967298, 5, maxAttempts", "operation, 3, 0, delaySeconds", "operation, 3, 301, delaySeconds",
			"operation, 3, 4294967298, delaySeconds", "request, 11, 5, maxAttempts", "request, 3, 301, delaySeconds" })
	void examineGivesOutsideLimitsWhenANumberOfTheRetryIsOutsideItsLimits(String type, String maxAttempts,
			String delaySeconds, String incorrect) {
		assertThat(errorsOf(Map.of("createCI_1", createCI(type, "GET", retryOf(maxAttempts, delaySeconds)))))
			.containsExactly(new Found("createCI_1", FIELD + "/" + incorrect, "outside-limits"));
	}

	@ParameterizedTest(name = "{1} in the node type {0}")
	@CsvSource(delimiter = '|', textBlock = """
			operation | { "maxAttempts": 3 }  | delaySeconds
			operation | { "delaySeconds": 5 } | maxAttempts
			request   | { "maxAttempts": 3 }  | delaySeconds
			request   | { "delaySeconds": 5 } | maxAttempts
			""", quoteCharacter = '`')
	void examineGivesMissingFieldWhenTheRetryHasOnly1OfThe2Fields(String type, String retry, String missing) {
		assertThat(errorsOf(Map.of("createCI_1", createCI(type, "GET", retry))))
			.containsExactly(new Found("createCI_1", FIELD + "/" + missing, "missing-field"));
	}

	/// A run reads no reference and no expression in these fields.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "true", "2.5", "\"3\"", "[ 3 ]", "\"{#global.tries}\"", "{ \"$oc_expr\": \"3\" }",
			"{ \"$oc_script\": { \"code\": \"return 3;\" } }" })
	void examineGivesWrongTypeWhenANumberOfTheRetryIsNoWholeNumber(String value) {
		assertThat(errorsOf(Map.of("createCI_1", createCI("operation", "GET", retryOf(value, "5")))))
			.containsExactly(new Found("createCI_1", FIELD + "/maxAttempts", "wrong-type"));
		assertThat(errorsOf(Map.of("createCI_1", createCI("request", "GET", retryOf("3", value)))))
			.containsExactly(new Found("createCI_1", FIELD + "/delaySeconds", "wrong-type"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "3", "\"3\"", "[ 3, 5 ]" })
	void examineGivesWrongTypeWhenTheRetryIsNoObject(String retry) {
		assertThat(errorsOf(Map.of("createCI_1", createCI("request", "GET", retry))))
			.containsExactly(new Found("createCI_1", FIELD, "wrong-type"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "operation", "request" })
	void examineGivesUnknownFieldWhenTheRetryHasAnotherField(String type) {
		String retry = "{ \"maxAttempts\": 3, \"delaySeconds\": 5, \"statusCodes\": [ 503 ] }";

		assertThat(errorsOf(Map.of("createCI_1", createCI(type, "GET", retry))))
			.containsExactly(new Found("createCI_1", FIELD + "/statusCodes", "unknown-field"));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			script_1   | {"type":"script","retry":{"maxAttempts":3,"delaySeconds":5},"code":"return 5;"}
			if_1       | {"type":"if","retry":{"maxAttempts":3,"delaySeconds":5},"condition":"1 == 1"}
			loop_1     | {"type":"loop","retry":{"maxAttempts":3,"delaySeconds":5},"items":"{#webhook.body.$.tickets[*]}"}
			parallel_1 | {"type":"parallel","retry":{"maxAttempts":3,"delaySeconds":5}}
			""", quoteCharacter = '`')
	void examineGivesUnknownFieldOnlyAtTheOtherNodeWhenANodeWithoutARequestHasARetry(String alias, String node) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("createCI_1", createCI("operation", "GET", CORRECT));
		nodes.put(alias, node);

		assertThat(errorsOf(nodes))
			.containsExactly(new Found(alias, "/draft/nodes/" + alias + "/retry", "unknown-field"));
	}

	/// The external system can do the work of such a request 2 times. Some systems also accept a method in lower case.
	@ParameterizedTest(name = "{1} in the node type {0}")
	@CsvSource({ "operation, POST", "operation, PATCH", "request, POST", "request, PATCH",
			"operation, Patch", "request, post" })
	void examineAndWarningsOfGiveAWarningAtTheRetryWhenTheMethodIsPostOrPatch(String type, String method) {
		assertThat(warningsOfTheSaveAndTheRead(createCI(type, method, CORRECT)))
			.containsExactly(new Found("createCI_1", FIELD, "retry-not-safe"));
	}

	/// The node after it has a warning, so the save looks for one.
	@ParameterizedTest(name = "{1} in the node type {0}")
	@CsvSource({ "operation, GET", "operation, PUT", "operation, DELETE", "operation, HEAD", "request, GET",
			"request, PUT", "request, DELETE", "request, HEAD" })
	void examineGivesNoWarningForTheNodeWhenARepeatOfItsMethodDoesNoDamage(String type, String method) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("createCI_1", createCI(type, method, CORRECT));
		nodes.put("createCI_2", createCI(type, "POST", CORRECT));

		assertThat(warningsOfTheSaveAndTheRead(nodes))
			.containsExactly(new Found("createCI_2", "/draft/nodes/createCI_2/retry", "retry-not-safe"));
	}

	private static String retryOf(String maxAttempts, String delaySeconds) {
		return "{ \"maxAttempts\": " + maxAttempts + ", \"delaySeconds\": " + delaySeconds + " }";
	}

	private static String createCI(String type, String method, String retry) {
		String connector = type.equals("operation") ? "\"connector\": \"6f1c2a\", " : "";
		return "{ \"type\": \"" + type + "\", " + connector + "\"retry\": " + retry + ", \"method\": \"" + method
				+ "\", \"url\": \"https://cmdb.example.com/objects\" }";
	}

	private static List<Found> errorsOf(Map<String, String> nodes) {
		return foundIn(WorkflowRules.examine(bodyOf(nodes)).errors());
	}

	private static List<Found> warningsOfTheSaveAndTheRead(String node) {
		return warningsOfTheSaveAndTheRead(Map.of("createCI_1", node));
	}

	private static List<Found> warningsOfTheSaveAndTheRead(Map<String, String> nodes) {
		WorkflowBody body = bodyOf(nodes);
		CheckResult save = WorkflowRules.examine(body);
		CheckResult read = WorkflowRules.warningsOf(body);
		assertThat(save.errors()).as("the errors of the save").isEmpty();
		assertThat(read.warnings()).as("the warnings of the read").isEqualTo(save.warnings());
		return foundIn(save.warnings());
	}

	private static List<Found> foundIn(List<Finding> findings) {
		return findings.stream()
			.map(finding -> new Found(finding.alias(), finding.path(), finding.code().code()))
			.toList();
	}

	private static WorkflowBody bodyOf(Map<String, String> nodes) {
		return WorkflowBody.parse(WorkflowFixture.withNodes(nodes).toString().getBytes(UTF_8)).orElseThrow();
	}

	private record Found(String alias, String path, String code) {

	}

}
