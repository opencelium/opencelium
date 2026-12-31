package io.opencelium.core.workflow.rules;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fake.FakeScriptEngine;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.script.ScriptCheck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class TemplateFileRulesTest {

	private static final String NAME = "Tickets to CMDB";

	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	/// 2 nodes have the place `ticketSystem`. The placeholders and the global variable are only names in the file.
	@Test
	void examineGivesNoErrorAndTheNameOfTheGlobalVariableWhenEachPlaceHasANodeAndEachNodeAPlace() {
		ObjectNode workflow = WorkflowFixture.withEachNodeType("ticketSystem", "connector_1");
		WorkflowFixture.setRequestBody(workflow, "createCI_1", "{ \"team\": \"{#global.defaultTeam}\" }");
		Map<String, String> invokersByPlace = new LinkedHashMap<>();
		invokersByPlace.put("ticketSystem", "Jira");
		invokersByPlace.put("connector_1", null);

		CheckResult result = examine(WorkflowTemplateRequests.file(NAME, invokersByPlace, workflow));

		assertThat(result.errors()).as("the errors").isEmpty();
		assertThat(result.globalVariables()).as("the names of the global variables").containsExactly("defaultTeam");
	}

	@Test
	void examineGivesNoErrorWhenTheFileHasNoDescriptionAndNoPlace() {
		ObjectNode file = withoutAPlace();
		file.remove("description");

		assertThat(errorsOf(file)).isEmpty();
	}

	/// 100 characters are the longest name, and a character above U+FFFF counts 1 time.
	@Test
	void examineGivesNoErrorWhenTheInvokerNameHas100Characters() {
		assertThat(errorsOf(withThePlace("ticketSystem", "\uD83D\uDE00".repeat(100)))).isEmpty();
	}

	@Test
	void examineNamesThePlaceWhenNoNodeNamesIt() {
		ObjectNode file = withThePlace("ticketSystem", "Jira");
		((ObjectNode) file.get("connectors")).putObject("connector_1").putNull("invoker");

		assertThat(errorsOf(file)).containsExactly(tuple(null, "/connectors/connector_1", "place-without-node"));
	}

	@Test
	void examineNamesEachNodeWhen2NodesNameAPlaceThatTheFileDoesNotHave() {
		ObjectNode file = WorkflowTemplateRequests.file(NAME, Map.of("cmdb", "i-doit"),
				WorkflowFixture.withEachNodeType("ticketSystem", "cmdb"));

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(
				tuple("getTickets_1", "/draft/nodes/getTickets_1/connector", "unknown-place"),
				tuple("updateTicket_1", "/draft/nodes/updateTicket_1/connector", "unknown-place"));
	}

	@Test
	void examineGivesAllErrorsTogetherWhenAFieldAPlaceANodeAndAReferenceAreIncorrect() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation("ticketSystem"));
		nodes.put("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": "{#getTicket_9.rs.body.$.id}" } }
				""");
		ObjectNode file = WorkflowTemplateRequests.file("", Map.of("cmdb", "i-doit"), WorkflowFixture.withNodes(nodes));

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(tuple(null, "/name", "outside-limits"),
				tuple(null, "/connectors/cmdb", "place-without-node"),
				tuple("getTickets_1", "/draft/nodes/getTickets_1/connector", "unknown-place"),
				tuple("request_1", "/draft/nodes/request_1/request/body", "reference-unknown-node"));
	}

	@ParameterizedTest(name = "{1}: {2}")
	@MethodSource({ "incorrectFields", "incorrectPlaces" })
	void examineNamesTheFieldWhenAFieldOutsideTheDraftIsIncorrect(ObjectNode file, String path, String code) {
		assertThat(errorsOf(file)).containsExactly(tuple(null, path, code));
	}

	static Stream<Arguments> incorrectFields() {
		return Stream.of(changed(file -> file.remove("name"), "/name", "missing-field"),
				changed(file -> file.put("name", ""), "/name", "outside-limits"),
				changed(file -> file.put("name", "n".repeat(101)), "/name", "outside-limits"),
				changed(file -> file.put("name", "Tickets\u0007"), "/name", "control-character"),
				changed(file -> file.put("name", 5), "/name", "wrong-type"),
				changed(file -> file.put("description", "d".repeat(1_001)), "/description", "outside-limits"),
				changed(file -> file.put("description", 5), "/description", "wrong-type"),
				changed(file -> file.remove("connectors"), "/connectors", "missing-field"),
				changed(file -> file.putArray("connectors"), "/connectors", "wrong-type"),
				changed(file -> file.remove("draft"), "/draft", "missing-field"),
				changed(file -> file.putArray("draft"), "/draft", "wrong-type"),
				changed(file -> file.put("owner", "anna@acme.com"), "/owner", "unknown-field"),
				changed(file -> file.putArray("globalVariables"), "/globalVariables", "unknown-field"));
	}

	static Stream<Arguments> incorrectPlaces() {
		String place = "/connectors/ticketSystem";
		String invoker = place + "/invoker";
		return Stream.of(changedPlace(connectors -> connectors.put("ticketSystem", "Jira"), place, "wrong-type"),
				changedPlace(connectors -> connectors.putObject("ticketSystem"), invoker, "missing-field"),
				changedPlace(connectors -> connectors.withObject("/ticketSystem").put("key", "6f1c2a"), place + "/key",
						"unknown-field"),
				changedPlace(connectors -> connectors.withObject("/ticketSystem").put("invoker", ""), invoker,
						"outside-limits"),
				changedPlace(connectors -> connectors.withObject("/ticketSystem").put("invoker", "n".repeat(101)),
						invoker, "outside-limits"),
				changedPlace(connectors -> connectors.withObject("/ticketSystem").put("invoker", "Jira\n"), invoker,
						"control-character"),
				changedPlace(connectors -> connectors.withObject("/ticketSystem").put("invoker", 5), invoker,
						"wrong-type"));
	}

	/// The JSON escape is the only form of half of a surrogate pair in a file. The database would keep another name.
	@Test
	void examineGivesInvalidValueWhenTheInvokerNameHasHalfOfASurrogatePair() {
		String file = withThePlace("ticketSystem", "HALF").toString().replace("HALF", "Jira\\ud800");

		assertThat(errorsOf(file)).containsExactly(tuple(null, "/connectors/ticketSystem/invoker", "invalid-value"));
	}

	/// The node names the place, so the place has no other error. The path has `~1` for `/` and `~0` for `~`.
	@ParameterizedTest(name = "{1}")
	@MethodSource("incorrectNames")
	void examineGivesInvalidPlaceNameWhenTheNameOfAPlaceIsNoId(String name, String path) {
		assertThat(errorsOf(withThePlace(name, "Jira"))).containsExactly(tuple(null, path, "invalid-place-name"));
	}

	static Stream<Arguments> incorrectNames() {
		return Stream.of(arguments("ticket system", "/connectors/ticket system"),
				arguments("1_ticketSystem", "/connectors/1_ticketSystem"),
				arguments("p".repeat(101), "/connectors/" + "p".repeat(101)), arguments("a/b~c", "/connectors/a~1b~0c"));
	}

	/// A file of 10 MB can have many thousands of errors, and a response has 100 or less.
	@Test
	void examineGives100ErrorsWhen60PlacesAnd60NodesAreIncorrect() {
		Map<String, String> invokersByPlace = new LinkedHashMap<>();
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int number = 1; number <= 60; number++) {
			invokersByPlace.put("place_" + number, "Jira");
			nodes.put("request_" + number, "{ \"type\": \"request\", \"method\": \"GET\" }");
		}

		assertThat(errorsOf(WorkflowTemplateRequests.file(NAME, invokersByPlace, WorkflowFixture.withNodes(nodes))))
			.hasSize(100);
	}

	private static Arguments changed(Consumer<ObjectNode> change, String path, String code) {
		ObjectNode file = withoutAPlace();
		change.accept(file);
		return arguments(file, path, code);
	}

	private static Arguments changedPlace(Consumer<ObjectNode> change, String path, String code) {
		ObjectNode file = withThePlace("ticketSystem", "Jira");
		change.accept((ObjectNode) file.get("connectors"));
		return arguments(file, path, code);
	}

	private static ObjectNode withoutAPlace() {
		return WorkflowTemplateRequests.file(NAME, Map.of(), WorkflowFixture.withNode("request_1", REQUEST));
	}

	private static ObjectNode withThePlace(String name, String invoker) {
		return WorkflowTemplateRequests.file(NAME, Map.of(name, invoker),
				WorkflowFixture.withNode("getTickets_1", operation(name)));
	}

	private static String operation(String place) {
		return """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/tickets" }
				""".formatted(place);
	}

	private static List<Tuple> errorsOf(ObjectNode file) {
		return errorsOf(file.toString());
	}

	private static List<Tuple> errorsOf(String file) {
		return examine(file).errors()
			.stream()
			.map(error -> tuple(error.alias(), error.path(), error.code().code()))
			.toList();
	}

	private static CheckResult examine(ObjectNode file) {
		return examine(file.toString());
	}

	private static CheckResult examine(String file) {
		return TemplateFileRules.examine(
				WorkflowBody.parse(file.getBytes(StandardCharsets.UTF_8)).orElseThrow(),
				Optional.of(FakeScriptEngine.thatGives(new ScriptCheck.Correct())));
	}

}
