package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.StopScripts;
import io.opencelium.core.testsupport.fixture.StopScripts.Cause;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.variables.facts.VariableFacts;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.reference.ReferencePath;

import static io.opencelium.core.testsupport.fixture.StopScripts.asANode;
import static io.opencelium.core.testsupport.fixture.StopScripts.inAField;
import static io.opencelium.core.testsupport.fixture.StopScripts.lastLine;
import static io.opencelium.core.testsupport.fixture.StopScripts.warning;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class OpenPlaceRulesTest {

	static final List<Cause> CAUSES = StopScripts.CAUSES;

	private static final String NODES = "/draft/nodes/";

	private static final String BODY = NODES + "request_1/request/body";

	private static final String STOP_SCRIPT = "stop-script";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("placesOfAStopScript")
	void examineAndWarningsOfNameTheOpenPlaceWithItsCauseAndItsRepairWhenAStopScriptStandsThere(String path,
			String alias, String node) {
		ObjectNode workflow = WorkflowFixture.withNode(alias, node);

		assertThat(openPlacesOfTheSaveAndTheRead(workflow))
			.containsExactly(Map.of("alias", alias, "path", NODES + alias + path, "code", "stop-script", "cause",
					"xml-response", "message", "The value comes from an XML response, and a path reads only JSON.",
					"repair", "Read the full response as a text in an input of a script, for example"
							+ " {#getUser_1.rs.body.$}. Find the value in this text, and return it."));
	}

	/// Each field that accepts a script, and the script node, whose path has no field.
	static Stream<Arguments> placesOfAStopScript() {
		String stopScript = lastLine("xml-response");
		return Stream.concat(
				ScriptPlaceRulesTest.places()
					.map(Arguments::get)
					.map(place -> arguments(place[0], place[1],
							((String) place[2]).replace("VALUE", inAField(stopScript)))),
				Stream.of(arguments("", "script_1", asANode(stopScript))));
	}

	@ParameterizedTest(name = "{0}")
	@FieldSource("CAUSES")
	void examineAndWarningsOfGiveTheFixedTextsOfTheCauseWhenTheLastLineNamesIt(Cause cause) {
		ObjectNode workflow = WorkflowFixture.withNode("script_1", asANode(lastLine(cause.name())));

		assertThat(openPlacesOfTheSaveAndTheRead(workflow)).singleElement()
			.satisfies(warning -> assertThat(warning).containsEntry("cause", cause.name())
				.containsEntry("message", cause.message())
				.containsEntry("repair", cause.repair()));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "a field binding", "XML-RESPONSE", "xml-response ", "stop-script" })
	void examineAndWarningsOfGiveTheCauseOtherWhenTheTextOfTheLastLineIsNoCause(String text) {
		ObjectNode workflow = WorkflowFixture.withNode("script_1", asANode(lastLine(text)));

		assertThat(openPlacesOfTheSaveAndTheRead(workflow))
			.containsExactly(warning("script_1", NODES + "script_1", "other"));
	}

	/// The comment holds old code, which can have each text.
	@Test
	void examineAndWarningsOfReadTheCauseOnlyFromTheLastLineWhenTheCommentNamesAnotherOne() {
		String code = """
				// {%#FFCFB5.(response).body.$.devices.device[0].name%}
				// throw new Error('Not converted: jump. Replace this script.');
				throw new Error('Not converted: xml-response. Replace this script.');""";
		ObjectNode workflow = withBody("{ \"Name\": " + inAField(code) + " }");

		assertThat(openPlacesOfTheSaveAndTheRead(workflow))
			.containsExactly(warning("request_1", BODY + "/Name", "xml-response"));
	}

	/// The node `script_1` shows that the rules look for open places in this workflow.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "throw new Error('Not converted: jump. Replace this script.');\nreturn 5;",
			"// throw new Error('Not converted: jump. Replace this script.');",
			"if (limit) throw new Error('Not converted: jump. Replace this script.');",
			"throw new Error(\"Not converted: jump. Replace this script.\");",
			"throw new Error('Not converted: jump. Replace this script.')",
			"throw new Error('Not converted: jump.');", "throw new Error('jump. Replace this script.');" })
	void examineAndWarningsOfNameNoOpenPlaceWhenTheLastLineHasAnotherForm(String code) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("script_1", asANode(lastLine("jump")));
		nodes.put("script_2", asANode(code));

		assertThat(openPlacesOfTheSaveAndTheRead(WorkflowFixture.withNodes(nodes)))
			.containsExactly(warning("script_1", NODES + "script_1", "jump"));
	}

	@Test
	void examineAndWarningsOfNameOnlyTheScriptWhenATextOfTheWorkflowAlsoHasTheLastLine() {
		String line = lastLine("jump");
		String anInput = JSON.createObjectNode().put("note", line).put("code", line).toString();
		ObjectNode workflow = withBody("""
				{ "note": %s,
				  "converted": { "$oc_script": { "inputs": { "old": %s }, "code": "return old;" } },
				  "title": %s }
				""".formatted(JSON.writeValueAsString(line), anInput, inAField(line)));

		assertThat(openPlacesOfTheSaveAndTheRead(workflow))
			.containsExactly(warning("request_1", BODY + "/title", "jump"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"New\"", "null", "\"{#webhook.body.$.name}\"", "{ \"$oc_expr\": \"1 == 1\" }",
			"{ \"$oc_script\": { \"code\": \"return 'New';\" } }" })
	void examineAndWarningsOfNameOnlyTheOtherOpenPlaceWhenAnotherValueIsInPlaceOfAStopScript(String repair) {
		String title = inAField(lastLine("unknown-source"));
		ObjectNode before = withBody("{ \"Name\": " + inAField(lastLine("xml-response")) + ", \"Title\": " + title + " }");
		ObjectNode repaired = withBody("{ \"Name\": " + repair + ", \"Title\": " + title + " }");

		Map<String, Object> theOtherOne = warning("request_1", BODY + "/Title", "unknown-source");
		assertThat(openPlacesOfTheSaveAndTheRead(before)).as("the open places before the repair")
			.containsExactlyInAnyOrder(warning("request_1", BODY + "/Name", "xml-response"), theOtherOne);
		assertThat(openPlacesOfTheSaveAndTheRead(repaired)).as("the open places after the repair")
			.containsExactly(theOtherOne);
	}

	/// The stop scripts stand before the nodes with the other warnings, so the order of the nodes does not decide. A
	/// placeholder, a code, an operation and an empty LOOP give the other warnings.
	@Test
	void examineAndWarningsOfGiveTheOpenPlacesAfterTheConnectorAndTheGlobalVariableAndBeforeTheOtherWarnings() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": " + inAField(lastLine("list")) + " }");
		nodes.put("script_1", asANode(lastLine("jump")));
		nodes.put("script_2", asANode("return '{#draft}';"));
		nodes.put("operation_1", operation("usable", "{ \"$oc_expr\": \"{password}\" }"));
		nodes.put("operation_2", operation("not-usable", "{ \"team\": \"{#global.team}\" }"));
		WorkflowBody workflow = bodyOf(WorkflowFixture.withNodes(nodes));
		UnaryOperator<Set<String>> usable = _ -> Set.of("usable");
		UnaryOperator<Map<String, Set<String>>> noPublicItem = _ -> Map.of("usable", Set.of());
		BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> noVariable = (_,
				_) -> Map.of("team", new VariableFacts(false, false, false, Set.of()));

		CheckResult save = WorkflowRules.examine(workflow, storedNodesOf(workflow), List.of(), true, usable, noPublicItem,
				noVariable);
		CheckResult read = WorkflowRules.warningsOf(workflow, usable, noPublicItem, noVariable);

		assertThat(save.errors()).as("the errors of the save").isEmpty();
		for (CheckResult result : List.of(save, read)) {
			assertThat(result.warnings()).extracting(warning -> warning.code().code())
				.as("the warnings of the save, and then of the read")
				.startsWith("connector-not-usable", "global-variable-not-usable", STOP_SCRIPT, STOP_SCRIPT)
				.containsExactlyInAnyOrder("connector-not-usable", "global-variable-not-usable", STOP_SCRIPT,
						STOP_SCRIPT, "placeholder-not-usable", "reference-in-code", "block-empty");
		}
	}

	@Test
	void examineAndWarningsOfGive100OpenPlacesAndTheLastOneAfterTheRepairOfAnotherOneWhenAWorkflowHas101() {
		List<String> all = IntStream.rangeClosed(1, 101).mapToObj(i -> BODY + "/n" + i).toList();

		List<String> before = pathsOf(openPlacesOfTheSaveAndTheRead(withBody(stopScripts(101))));

		assertThat(before).as("the open places before the repair").hasSize(100).doesNotHaveDuplicates().isSubsetOf(all);
		String repaired = before.getFirst();
		ObjectNode workflow = withBody(stopScripts(101));
		((ObjectNode) workflow.at(BODY)).put(repaired.substring((BODY + "/").length()), "New");
		List<String> others = new ArrayList<>(all);
		others.remove(repaired);
		assertThat(pathsOf(openPlacesOfTheSaveAndTheRead(workflow))).as("the open places after the repair")
			.containsExactlyInAnyOrderElementsOf(others);
	}

	/// Each path has 40,039 to 40,041 characters: 24 paths are below 1,000,000 characters, and the 25th goes above it.
	@Test
	void examineAndWarningsOfGive25OpenPlacesWhenTheirPathsThenHaveMoreThan1000000Characters() {
		ObjectNode workflow = withBody("{ \"" + "k".repeat(40_000) + "\": " + stopScripts(100) + " }");

		assertThat(pathsOf(openPlacesOfTheSaveAndTheRead(workflow)).size()).isEqualTo(25);
	}

	/// The open places of a save as a response gives them. A read of the stored workflow gives the same ones.
	private static List<Map<String, Object>> openPlacesOfTheSaveAndTheRead(ObjectNode workflow) {
		WorkflowBody body = bodyOf(workflow);
		CheckResult save = WorkflowRules.examine(body);
		assertThat(save.errors()).as("the errors of the save").isEmpty();
		List<Map<String, Object>> openPlaces = openPlacesIn(save);
		assertThat(openPlacesIn(WorkflowRules.warningsOf(body))).as("the open places of the read").isEqualTo(openPlaces);
		return openPlaces;
	}

	private static List<Map<String, Object>> openPlacesIn(CheckResult result) {
		return result.toResponse()
			.warnings()
			.stream()
			.map(warning -> WorkflowRequests.fieldsOf(JSON.writeValueAsString(warning)))
			.filter(warning -> STOP_SCRIPT.equals(warning.get("code")))
			.toList();
	}

	private static List<String> pathsOf(List<Map<String, Object>> warnings) {
		return warnings.stream().map(warning -> (String) warning.get("path")).toList();
	}

	private static String stopScripts(int count) {
		return IntStream.rangeClosed(1, count)
			.mapToObj(i -> "\"n" + i + "\": " + inAField(lastLine("other")))
			.collect(Collectors.joining(", ", "{ ", " }"));
	}

	private static ObjectNode withBody(String body) {
		return WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/objects",
				  "request": { "body": %s } }
				""".formatted(body));
	}

	private static String operation(String connector, String body) {
		return """
				{ "type": "operation", "connector": "%s", "method": "POST", "url": "{url}/objects",
				  "request": { "body": %s } }
				""".formatted(connector, body);
	}

	private static WorkflowBody bodyOf(ObjectNode workflow) {
		return WorkflowBody.parse(workflow.toString().getBytes(UTF_8)).orElseThrow();
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> storedNodesOf(WorkflowBody workflow) {
		return (Map<String, Object>) ((Map<String, Object>) workflow.fields().get("draft")).get("nodes");
	}

}
