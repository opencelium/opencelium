package io.opencelium.core.workflow.rules;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The rules of the field {@code onError}, which says what a failed request of a node does, and of the references to the
 * result of such a node:
 * <ul>
 * <li>An {@code operation} and a {@code request} node can have the field, with the text {@code stop} or {@code continue}.
 * Another text gives {@code invalid-value}, and another JSON type gives {@code wrong-type}, also a {@code null}.</li>
 * <li>Each other node type sends no request, so the field gives {@code unknown-field}.</li>
 * <li>A later node can read <code>{#createCI_1.failed}</code>, also in the condition of an IF. The reference has no path,
 * and only an {@code operation} and a {@code request} node have {@code failed}: another form and another node type give
 * {@code invalid-reference}.</li>
 * </ul>
 */
class NodeOnErrorRulesTest {

	private static final String READER = "/draft/nodes/sendReport_1/request/body";

	@ParameterizedTest(name = "{1} at the type {0}")
	@CsvSource({ "operation, stop", "operation, continue", "request, stop", "request, continue" })
	void examineGivesNoErrorWhenANodeWithARequestHasACorrectOnError(String type, String onError) {
		assertThat(errorsOf(createCI(type, "\"" + onError + "\""), Map.of())).isEmpty();
	}

	@ParameterizedTest(name = "{1} at the type {0}")
	@CsvSource(delimiter = '|', textBlock = """
			operation | "skip"
			operation | "Continue"
			operation | "continue "
			operation | ""
			operation | "{#global.mode}"
			request   | "skip"
			request   | "STOP"
			""")
	void examineGivesInvalidValueWhenOnErrorIsAnotherText(String type, String onError) {
		assertThat(errorsOf(createCI(type, onError), Map.of()))
			.containsExactly(new Found("createCI_1", "/draft/nodes/createCI_1/onError", "invalid-value"));
	}

	@ParameterizedTest(name = "{1} at the type {0}")
	@CsvSource(delimiter = '|', textBlock = """
			operation | null
			operation | true
			operation | 5
			operation | ["continue"]
			request   | null
			request   | {"value":"continue"}
			""", quoteCharacter = '`')
	void examineGivesWrongTypeWhenOnErrorIsNoText(String type, String onError) {
		assertThat(errorsOf(createCI(type, onError), Map.of()))
			.containsExactly(new Found("createCI_1", "/draft/nodes/createCI_1/onError", "wrong-type"));
	}

	/** The node before it has the same field with the same value, and it has no error. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			script_1   | {"type":"script","onError":"continue","code":"return 5;"}
			if_1       | {"type":"if","onError":"continue","condition":"1 == 1"}
			loop_1     | {"type":"loop","onError":"continue","items":"{#webhook.body.$.tickets[*]}"}
			parallel_1 | {"type":"parallel","onError":"continue"}
			""", quoteCharacter = '`')
	void examineGivesUnknownFieldOnlyAtTheOtherNodeWhenANodeWithoutARequestHasOnError(String alias, String node) {
		assertThat(errorsOf(createCI("operation", "\"continue\""), Map.of(alias, node)))
			.containsExactly(new Found(alias, "/draft/nodes/" + alias + "/onError", "unknown-field"));
	}

	/** The nodes have no {@code onError}: {@code failed} does not depend on it. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#createCI_1.failed}", "{#createCI_1.failed?}", "Failed: {#notify_1.failed}" })
	void examineGivesNoErrorWhenALaterNodeReadsFailedOfANodeWithARequest(String text) {
		assertThat(errorsOf(nodesWithTheReader(text))).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#createCI_1.failed}", "{#createCI_1.failed} == true",
			"!{#createCI_1.failed} && {#notify_1.failed?} orElse false" })
	void examineGivesNoErrorWhenAnIfReadsFailedInItsCondition(String condition) {
		Map<String, String> nodes = nodesWithTheReader("New report");
		nodes.put("if_2", "{ \"type\": \"if\", \"condition\": \"" + condition + "\" }");

		assertThat(errorsOf(nodes)).isEmpty();
	}

	/** The first text of the reader has a correct reference, so only the second one has the error. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#script_1.failed}", "{#if_1.failed}", "{#loop_1.failed}", "{#parallel_1.failed}",
			"{#createCI_1.failed.$}", "{#createCI_1.failed.$.id}", "{#createCI_1.rs.failed}" })
	void examineGivesInvalidReferenceOnlyAtTheSecondTextWhenItReadsFailedOfAnotherNodeTypeOrInAWrongForm(String text) {
		Map<String, String> nodes = nodesWithTheReader("New report");
		nodes.put("sendReport_1", request("[ \"{#createCI_1.failed}\", \"" + text + "\" ]"));

		assertThat(errorsOf(nodes)).containsExactly(new Found("sendReport_1", READER + "/1", "invalid-reference"));
	}

	@Test
	void examineGivesReferenceNotBeforeWhenANodeReadsFailedOfALaterNode() {
		Map<String, String> nodes = nodesWithTheReader("New report");
		nodes.put("createCI_1", request("\"{#sendReport_1.failed}\""));

		assertThat(errorsOf(nodes)).containsExactly(
				new Found("createCI_1", "/draft/nodes/createCI_1/request/body", "reference-not-before"));
	}

	/**
	 * A node of each type, each one in the order before the last node {@code sendReport_1}.
	 *
	 * @param text the body of the request of {@code sendReport_1}
	 */
	private static Map<String, String> nodesWithTheReader(String text) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("createCI_1", """
				{ "type": "operation", "connector": "6f1c2a", "method": "POST", "url": "{url}/objects" }""");
		nodes.put("notify_1", request("\"New object\""));
		nodes.put("script_1", "{ \"type\": \"script\", \"code\": \"return 5;\" }");
		nodes.put("if_1", "{ \"type\": \"if\", \"condition\": \"1 == 1\" }");
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#webhook.body.$.tickets[*]}\" }");
		nodes.put("parallel_1", "{ \"type\": \"parallel\" }");
		nodes.put("sendReport_1", request("\"" + text + "\""));
		return nodes;
	}

	/** @param onError the JSON text of the value */
	private static String createCI(String type, String onError) {
		String connector = type.equals("operation") ? "\"connector\": \"6f1c2a\", " : "";
		return "{ \"type\": \"" + type + "\", " + connector + "\"onError\": " + onError
				+ ", \"method\": \"POST\", \"url\": \"https://cmdb.example.com/objects\" }";
	}

	/** @param body the JSON text of the body */
	private static String request(String body) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"https://chat.example.com/messages\","
				+ " \"request\": { \"body\": " + body + " } }";
	}

	/** The errors of a workflow with the node {@code createCI_1} and the later nodes. */
	private static List<Found> errorsOf(String createCI, Map<String, String> laterNodes) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("createCI_1", createCI);
		nodes.putAll(laterNodes);
		return errorsOf(nodes);
	}

	private static List<Found> errorsOf(Map<String, String> nodes) {
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);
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
