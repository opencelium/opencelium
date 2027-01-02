package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.OldTemplateFiles;
import io.opencelium.core.workflow.shared.CheckResponse;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.cmdbMethod;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.container;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.httpRequest;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loop;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.methodOfOpenCelium4;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.webhook;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFromAndTo;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class OldStepsTest {

	private static final int MAX_LEVELS = 20;

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/// The file names the methods in another sequence than their indexes.
	@Test
	void convertPutsTheStepsIntoTheOrderOfTheirNumbersWhenTheFileHasAnIfAndALoop() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method("10", "last"), method("1_10", "fourth"),
				condition("1"), method("2_0_0", "fifth"), method("1_2", "third"), loop("2"), method("0", "first"),
				condition("2_0"), method("1_0", "second")));

		assertThat(converted.orderWithoutScripts()).isEqualTo(orderOf("""
				[ { "alias": "first_1" },
				  { "alias": "if_1",
				    "then": [ { "alias": "second_1" }, { "alias": "third_1" }, { "alias": "fourth_1" } ], "else": [] },
				  { "alias": "loop_1",
				    "body": [ { "alias": "if_2", "then": [ { "alias": "fifth_1" } ], "else": [] } ] },
				  { "alias": "last_1" } ]
				"""));
		assertThat(converted.aliasesOf("if")).containsExactlyInAnyOrder("if_1", "if_2");
		assertThat(converted.aliasesOf("loop")).containsExactly("loop_1");
	}

	@Test
	void convertPutsTheStepLastWhenItsNumberHas20Digits() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method("99999999999999999999", "last"),
				method("3", "second"), method("0", "first")));

		assertThat(aliasesInOrder(converted)).containsExactly("first_1", "second_1", "last_1");
	}

	/// Each of the 2 containers starts its indexes at 0.
	@Test
	void convertPutsTheStepsOfFromConnectorFirstWhenTheStepsAreIn2Containers() {
		ConvertedTemplate converted = ConvertedTemplate.of(withFromAndTo(
				container(OldTemplateFiles.DESK, "Service Desk", methodOfOpenCelium4("0", "first"), loop("1"),
						methodOfOpenCelium4("1_0", "second")),
				container(OldTemplateFiles.CMDB, "CMDB", methodOfOpenCelium4("0", "third"), condition("1"),
						methodOfOpenCelium4("1_0", "fourth"))));

		assertThat(converted.orderWithoutScripts()).isEqualTo(orderOf("""
				[ { "alias": "first_1" },
				  { "alias": "loop_1", "body": [ { "alias": "second_1" } ] },
				  { "alias": "third_1" },
				  { "alias": "if_1", "then": [ { "alias": "fourth_1" } ], "else": [] } ]
				"""));
	}

	@Test
	void convertGivesAnOperationNodeAndARequestNodeWhenTheFileHasAMethodAndAnHttpRequest() {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "cmdb.objects.read"), httpRequest("1", "send.message")));

		assertThat(converted.node("cmdb_objects_read_1")).containsEntry("type", "operation")
			.containsEntry("operation", "cmdb_objects_read")
			.containsEntry("connector", "connector_1")
			.containsEntry("name", "cmdb.objects.read");
		assertThat(converted.node("send_message_1")).containsEntry("type", "request")
			.containsEntry("name", "send.message")
			.doesNotContainKeys("connector", "operation");
	}

	@Test
	void convertGivesAnOperationNodeWhenAMethodOfVersion5HasNoMethodType() {
		ObjectNode withoutTheField = cmdbMethod("1", "objects.read");
		withoutTheField.remove("methodType");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "tickets.read").putNull("methodType"), withoutTheField));

		assertThat(converted.node("tickets_read_1")).containsEntry("type", "operation")
			.containsEntry("operation", "tickets_read")
			.containsEntry("connector", "connector_1");
		assertThat(converted.node("objects_read_1")).containsEntry("type", "operation")
			.containsEntry("operation", "objects_read")
			.containsEntry("connector", "connector_2");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("labels")
	void convertGivesTheLabelOrTheOldNameIn100CharactersWhenItNamesANode(String rule, @Nullable String label,
			String oldName, String alias, String name) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", oldName).put("label", label)));

		assertThat(converted.node(alias)).containsEntry("name", name);
	}

	static Stream<Arguments> labels() {
		return Stream.of(arguments("a label", "Read the open tickets", "tickets.read", "tickets_read_1",
				"Read the open tickets"),
				arguments("no label", null, "tickets.read", "tickets_read_1", "tickets.read"),
				arguments("a label of 101 characters", "x".repeat(101), "tickets.read", "tickets_read_1",
						"x".repeat(100)),
				arguments("no label and a name of 120 characters", null, "v".repeat(120), "v".repeat(98) + "_1",
						"v".repeat(100)));
	}

	@Test
	void convertGivesTheOldNameWhenTheMethodHasNoFieldForTheLabel() {
		ObjectNode method = method("0", "tickets.read");
		method.remove("label");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.node("tickets_read_1")).containsEntry("name", "tickets.read");
	}

	@Test
	void convertGivesTheLowestAvailableNumberWhenMethodsHaveTheSameId() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method("0", "tickets.read"),
				method("1", "tickets read"), method("2", "tickets.make"), httpRequest("3", "tickets.read")));

		assertThat(aliasesInOrder(converted)).containsExactly("tickets_read_1", "tickets_read_2", "tickets_make_1",
				"tickets_read_3");
	}

	/// The names differ only after their first 100 characters.
	@Test
	void convertCutsTheIdForTheNumberWhen10LongNamesGiveTheSameId() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(IntStream.range(0, 10)
			.mapToObj(i -> method(String.valueOf(i), "v".repeat(100) + i))
			.toArray(ObjectNode[]::new)));

		List<String> aliases = aliasesInOrder(converted);
		assertThat(aliases).hasSize(10);
		assertThat(aliases.getFirst()).isEqualTo("v".repeat(98) + "_1");
		assertThat(aliases.get(8)).isEqualTo("v".repeat(98) + "_9");
		assertThat(aliases.getLast()).isEqualTo("v".repeat(97) + "_10");
	}

	@Test
	void convertGivesEachNodeItsOwnAliasWhenTheNameOfAMethodIsThatOfAnotherNodeType() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method("0", "if"), condition("1"), loop("2"),
				method("2_0", "loop"), method("3", "script").put("jump", "0")));

		assertThat(converted.aliasesOf("operation")).hasSize(3);
		assertThat(aliasesInOrder(converted)).hasSize(5)
			.contains("if_1", "if_2")
			.anyMatch(alias -> alias.startsWith("script_"));
		assertThat(converted.orderWithoutScripts()).hasSize(4);
	}

	/// The first step of the file is not the first one of the order.
	@Test
	void convertGives1PlaceForEachConnectorInTheOrderOfTheNodesWhenMethodsShareAConnector() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method("1", "tickets.read"),
				cmdbMethod("0", "objects.read"), cmdbMethod("2", "objects.make"), httpRequest("3", "notify")));

		assertThat(converted.connectors()).isEqualTo(Map.of("connector_1", Map.of("invoker", "CMDB"), "connector_2",
				Map.of("invoker", "Service Desk")));
		assertThat(converted.node("objects_read_1")).containsEntry("connector", "connector_1");
		assertThat(converted.node("tickets_read_1")).containsEntry("connector", "connector_2");
		assertThat(converted.node("objects_make_1")).containsEntry("connector", "connector_1");
	}

	@Test
	void convertGivesThePlacesOfTheContainersWhenNoMethodNamesAConnector() {
		ConvertedTemplate converted = ConvertedTemplate.of(withFromAndTo(
				container(OldTemplateFiles.DESK, "Service Desk", methodOfOpenCelium4("0", "tickets.read")),
				container(OldTemplateFiles.CMDB, "CMDB", methodOfOpenCelium4("0", "objects.make"))));

		assertThat(converted.connectors()).isEqualTo(Map.of("connector_1", Map.of("invoker", "Service Desk"),
				"connector_2", Map.of("invoker", "CMDB")));
		assertThat(converted.node("tickets_read_1")).containsEntry("connector", "connector_1");
		assertThat(converted.node("objects_make_1")).containsEntry("connector", "connector_2");
	}

	@Test
	void convertGives1PlaceWhenThe2ContainersHaveTheSameConnector() {
		ConvertedTemplate converted = ConvertedTemplate.of(withFromAndTo(
				container(OldTemplateFiles.DESK, "Service Desk", methodOfOpenCelium4("0", "tickets.read")),
				container(OldTemplateFiles.DESK, "Service Desk", methodOfOpenCelium4("0", "tickets.make"))));

		assertThat(converted.connectors()).isEqualTo(Map.of("connector_1", Map.of("invoker", "Service Desk")));
		assertThat(converted.node("tickets_make_1")).containsEntry("connector", "connector_1");
	}

	@Test
	void convertGives1PlaceForEachInvokerWhenTheConnectorsHaveNoId() {
		ObjectNode desk = container(OldTemplateFiles.DESK, "Service Desk", methodOfOpenCelium4("0", "tickets.read"),
				methodOfOpenCelium4("1", "tickets.close"));
		desk.remove("connectorId");
		ObjectNode cmdb = container(OldTemplateFiles.CMDB, "CMDB", methodOfOpenCelium4("0", "objects.make"))
			.putNull("connectorId");

		ConvertedTemplate converted = ConvertedTemplate.of(withFromAndTo(desk, cmdb));

		assertThat(converted.connectors()).isEqualTo(Map.of("connector_1", Map.of("invoker", "Service Desk"),
				"connector_2", Map.of("invoker", "CMDB")));
		assertThat(converted.node("tickets_close_1")).containsEntry("connector", "connector_1");
		assertThat(converted.node("objects_make_1")).containsEntry("connector", "connector_2");
	}

	/// Each method shares the value of its container, so its text must not be made again for each one.
	@Test
	@Timeout(10)
	void convertEndsInTimeWhenManyMethodsShareAConnectorWithAVeryLongListAsItsId() {
		ObjectNode desk = container(OldTemplateFiles.DESK, "Service Desk");
		ArrayNode methods = (ArrayNode) desk.get("methods");
		IntStream.range(0, 10_000).forEach(i -> methods.addObject().put("index", String.valueOf(i)));
		ArrayNode id = desk.putArray("connectorId");
		IntStream.range(0, 200_000).forEach(id::add);

		OldTemplateResult result = convert(withFromAndTo(desk, container(OldTemplateFiles.CMDB, "CMDB")));

		assertThat(result).isInstanceOfSatisfying(OldTemplateResult.Converted.class,
				converted -> assertThat(converted.body().fields()).containsEntry("connectors",
						Map.of("connector_1", Map.of("invoker", "Service Desk"))));
	}

	@Test
	void convertGivesNoPlaceWhenAConnectorHasNoOperationNode() {
		ConvertedTemplate withoutASecondPlace = ConvertedTemplate.of(withFromAndTo(
				container(OldTemplateFiles.DESK, "Service Desk", methodOfOpenCelium4("0", "tickets.read")),
				container(OldTemplateFiles.CMDB, "CMDB", condition("0"))));
		ConvertedTemplate withoutAPlace = ConvertedTemplate.of(withSteps(httpRequest("0", "notify")));

		assertThat(withoutASecondPlace.connectors()).containsOnlyKeys("connector_1");
		assertThat(withoutAPlace.connectors()).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("filesWithoutACorrectInvoker")
	void convertGivesAPlaceWithoutAnInvokerWhenItsNameIsMissingOrIncorrect(String invoker, ObjectNode file) {
		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.connectors()).isEqualTo(Map.of("connector_1", Collections.singletonMap("invoker", null)));
	}

	static Stream<Arguments> filesWithoutACorrectInvoker() {
		ObjectNode withoutTheField = method("0", "tickets.read");
		((ObjectNode) withoutTheField.get("connector")).remove("invoker");
		ObjectNode containerWithoutAName = container(OldTemplateFiles.DESK, "Service Desk",
				methodOfOpenCelium4("0", "tickets.read"));
		((ObjectNode) containerWithoutAName.get("invoker")).putNull("name");
		return Stream.of(arguments("null in a method", withInvokerOfTheMethod("null")),
				arguments("a number in a method", withInvokerOfTheMethod("5")),
				arguments("an object in a method", withInvokerOfTheMethod("{}")),
				arguments("an empty text in a method", withInvokerOfTheMethod("\"\"")),
				arguments("a line feed in a method", withInvokerOfTheMethod("\"Service\\nDesk\"")),
				arguments("101 characters in a method", withInvokerOfTheMethod("\"" + "x".repeat(101) + "\"")),
				arguments("no field in a method", withSteps(withoutTheField)),
				arguments("null in a container", withFromAndTo(
						container(OldTemplateFiles.DESK, null, methodOfOpenCelium4("0", "tickets.read")),
						container(OldTemplateFiles.CMDB, "CMDB"))),
				arguments("a name with null in a container",
						withFromAndTo(containerWithoutAName, container(OldTemplateFiles.CMDB, "CMDB"))));
	}

	private static ObjectNode withInvokerOfTheMethod(String invoker) {
		ObjectNode method = method("0", "tickets.read");
		((ObjectNode) method.get("connector")).set("invoker", JSON.readTree(invoker));
		return withSteps(method);
	}

	@Test
	void convertGivesAStopScriptInPlaceOfTheStepWhenTheMethodIsAWebhook() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(loop("0"), webhook("0_0", "start.billing")));

		List<?> body = (List<?>) ConvertedTemplate.objectOf(converted.order().getFirst()).get("body");
		assertThat(body).singleElement().satisfies(entry -> {
			String alias = ConvertedTemplate.aliasOf(entry);
			assertThat(alias).isEqualTo("script_1");
			assertThat(converted.node(alias)).containsEntry("type", "script");
		});
		assertThat(converted.aliasesOf("operation")).isEmpty();
		assertThat(converted.aliasesOf("request")).isEmpty();
		assertThat(converted.connectors()).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"FTP\"", "5", "{}" })
	void convertGivesAStopScriptWithAWarningInPlaceOfTheStepWhenTheMethodTypeIsUnknown(String methodType) {
		ObjectNode method = method("0", "files.copy");
		method.set("methodType", JSON.readTree(methodType));

		assertOnlyAStopScript(ConvertedTemplate.of(withSteps(method)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("operatorsWithoutAKnownType")
	void convertGivesAStopScriptWithAWarningInPlaceOfTheStepWhenTheTypeOfAnOperatorIsUnknown(String rule,
			ObjectNode operator) {
		ObjectNode file = withSteps();
		operatorsOf(file).add(operator);

		assertOnlyAStopScript(ConvertedTemplate.of(file));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("operatorsWithoutAKnownType")
	void convertRefusesTheFileAndNamesTheIndexOfTheInnerStepWhenTheTypeOfTheOperatorAboveIsUnknown(String rule,
			ObjectNode operator) {
		ObjectNode file = withSteps(method("0_0", "tickets.read"));
		operatorsOf(file).add(operator);

		assertInvalidAt("0_0", file);
	}

	static Stream<Arguments> operatorsWithoutAKnownType() {
		ObjectNode withoutTheField = condition("0");
		withoutTheField.remove("type");
		return Stream.of(arguments("an unknown text", condition("0").put("type", "switch")),
				arguments("null", condition("0").putNull("type")), arguments("no field", withoutTheField));
	}

	/// The node is the last one of its list, because a stop script can also stand before the next node.
	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("partsAfterANode")
	void convertPutsStopScriptsDirectlyAfterTheNodeWhenTheMethodHasAJumpOrAGlobalWrite(String field, String value,
			int stopScripts) {
		ObjectNode method = method("0_0", "tickets.read");
		method.set(field, JSON.readTree(value));

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(condition("0"), method));

		assertThat(converted.order()).as("the order").hasSize(1);
		List<String> then = aliasesAfter("tickets_read_1",
				(List<?>) ConvertedTemplate.objectOf(converted.order().getFirst()).get("then"));
		assertThat(then).as("the nodes after the method").hasSize(stopScripts)
			.allSatisfy(alias -> assertThat(converted.node(alias)).containsEntry("type", "script"));
	}

	static Stream<Arguments> partsAfterANode() {
		return Stream.of(arguments("jump", "\"1_0\"", 1), arguments("jump", "null", 0),
				arguments("globalWrites", "{ \"global.limit\": \"50\" }", 1),
				arguments("globalWrites", "{ \"global.limit\": \"50\", \"global.region\": \"eu\" }", 2),
				arguments("globalWrites", "{}", 0), arguments("globalWrites", "null", 0));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "x", "1_", "_1", "1__0", "-1", "1.0", "1_a", " 1", "1-0" })
	void convertRefusesTheFileAndNamesTheIndexWhenTheIndexIsIncorrect(String index) {
		assertInvalidAt(index, withSteps(method("0", "tickets.read"), condition("1"), method(index, "tickets.make")));
	}

	@Test
	void convertRefusesTheFileWithoutAnIndexWhenAStepHasNoIndex() {
		ObjectNode withoutTheField = method("1", "tickets.make");
		withoutTheField.remove("index");
		ObjectNode withNull = condition("1").putNull("index");

		assertInvalidAt(null, withSteps(method("0", "tickets.read"), withoutTheField));
		assertInvalidAt(null, withSteps(method("0", "tickets.read"), withNull));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"\"", "true", "[ \"1\" ]", "{ \"index\": \"1\" }" })
	void convertRefusesTheFileWhenTheIndexIsEmptyOrNoText(String index) {
		ObjectNode method = method("1", "tickets.make");
		method.set("index", JSON.readTree(index));

		OldTemplateResult result = convert(withSteps(method("0", "tickets.read"), method));

		assertThat(result).isInstanceOf(OldTemplateResult.InvalidOldTemplate.class);
	}

	@Test
	void convertRefusesTheFileAndNamesTheIndexWhenANumberHasALeadingZero() {
		assertInvalidAt("01", withSteps(method("0", "tickets.read"), method("01", "tickets.make")));
		assertInvalidAt("1_00",
				withSteps(method("0", "tickets.read"), condition("1"), method("1_00", "tickets.make")));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(quoteCharacter = '`', textBlock = """
			methods, "text"
			methods, 5
			methods, {}
			operators, "text"
			operators, 5
			operators, {}
			""")
	void convertRefusesTheFileWithoutAnIndexWhenTheStepsAreNoList(String field, String value) {
		ObjectNode file = OldTemplateFiles.correct();
		fromConnectorOf(file).set(field, JSON.readTree(value));

		assertInvalidAt(null, file);
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(quoteCharacter = '`', textBlock = """
			fromConnector, "text"
			fromConnector, 5
			fromConnector, []
			toConnector, "text"
			toConnector, 5
			toConnector, []
			""")
	void convertRefusesTheFileWithoutAnIndexWhenAContainerIsNoObject(String container, String value) {
		ObjectNode file = withAMethodInEachContainer();
		((ObjectNode) file.get("connection")).set(container, JSON.readTree(value));

		assertInvalidAt(null, file);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"text\"", "5", "[]" })
	void convertRefusesTheFileWithoutAnIndexWhenTheConnectionIsNoObject(String value) {
		ObjectNode file = withAMethodInEachContainer();
		file.set("connection", JSON.readTree(value));

		assertInvalidAt(null, file);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "fromConnector, objects_read_1", "toConnector, tickets_read_1" })
	void convertGivesTheStepsOfTheOtherContainerWhenAContainerIsNullOrMissing(String container, String alias) {
		ObjectNode withNull = withAMethodInEachContainer();
		((ObjectNode) withNull.get("connection")).putNull(container);
		ObjectNode withoutTheField = withAMethodInEachContainer();
		((ObjectNode) withoutTheField.get("connection")).remove(container);

		assertThat(aliasesInOrder(ConvertedTemplate.of(withNull))).containsExactly(alias);
		assertThat(aliasesInOrder(ConvertedTemplate.of(withoutTheField))).containsExactly(alias);
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(quoteCharacter = '`', textBlock = """
			methods, "text"
			methods, 5
			methods, null
			methods, []
			operators, "text"
			operators, 5
			operators, null
			operators, []
			""")
	void convertRefusesTheFileWithoutAnIndexWhenAStepIsNoObject(String field, String entry) {
		ObjectNode file = OldTemplateFiles.correct();
		((ArrayNode) fromConnectorOf(file).get(field)).add(JSON.readTree(entry));

		assertInvalidAt(null, file);
	}

	@Test
	void convertGivesTheOtherStepsWhenTheFieldOfTheMethodsOrOfTheOperatorsIsNullOrMissing() {
		ObjectNode onlyOperators = withSteps(condition("0"));
		ObjectNode onlyMethods = withSteps(method("0", "tickets.read"));

		fromConnectorOf(onlyOperators).putNull("methods");
		fromConnectorOf(onlyMethods).putNull("operators");
		ConvertedTemplate withNullForTheMethods = ConvertedTemplate.of(onlyOperators);
		ConvertedTemplate withNullForTheOperators = ConvertedTemplate.of(onlyMethods);
		fromConnectorOf(onlyOperators).remove("methods");
		fromConnectorOf(onlyMethods).remove("operators");

		assertThat(aliasesInOrder(withNullForTheMethods)).containsExactly("if_1");
		assertThat(aliasesInOrder(withNullForTheOperators)).containsExactly("tickets_read_1");
		assertThat(aliasesInOrder(ConvertedTemplate.of(onlyOperators))).containsExactly("if_1");
		assertThat(aliasesInOrder(ConvertedTemplate.of(onlyMethods))).containsExactly("tickets_read_1");
	}

	@Test
	void convertRefusesTheFileAndNamesTheIndexWhenItOccurs2Times() {
		assertInvalidAt("1", withSteps(method("0", "tickets.read"), method("1", "tickets.make"),
				method("1", "tickets.close")));
		assertInvalidAt("1", withSteps(method("0", "tickets.read"), method("1", "tickets.make"), condition("1")));
		assertInvalidAt("0", withFromAndTo(
				container(OldTemplateFiles.DESK, "Service Desk", methodOfOpenCelium4("1", "tickets.read")),
				container(OldTemplateFiles.CMDB, "CMDB", methodOfOpenCelium4("0", "objects.read"),
						methodOfOpenCelium4("0", "objects.make"))));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("stepsWithoutAnIfOrALoopAbove")
	void convertRefusesTheFileAndNamesTheIndexWhenNoIfAndNoLoopIsAboveTheStep(String index, ObjectNode file) {
		assertInvalidAt(index, file);
	}

	static Stream<Arguments> stepsWithoutAnIfOrALoopAbove() {
		return Stream.of(
				arguments("1_0", withSteps(method("0", "tickets.read"), method("1_0", "tickets.make"))),
				arguments("0_0", withSteps(method("0", "tickets.read"), method("0_0", "tickets.make"))),
				arguments("0_1_0", withSteps(condition("0"), method("0_0", "tickets.read"),
						method("0_1_0", "tickets.make"))),
				arguments("1_0", withFromAndTo(
						container(OldTemplateFiles.DESK, "Service Desk", methodOfOpenCelium4("0", "tickets.read"),
								condition("1")),
						container(OldTemplateFiles.CMDB, "CMDB", methodOfOpenCelium4("0", "objects.read"),
								methodOfOpenCelium4("1_0", "objects.make")))));
	}

	@Test
	void convertAcceptsTheStepsWhenTheOrderHas20Levels() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(stepsInEachOther(MAX_LEVELS)));

		assertThat(converted.aliasesOf("loop")).hasSize(MAX_LEVELS - 1);
		assertThat(converted.aliasesOf("operation")).containsExactly("tickets_read_1");
	}

	@ParameterizedTest(name = "{0} levels")
	@ValueSource(ints = { MAX_LEVELS + 1, 2_000 })
	void convertRefusesTheFileWhenTheOrderHasMoreLevelsThanADraft(int levels) {
		assertThat(convert(withSteps(stepsInEachOther(levels))))
			.isInstanceOf(OldTemplateResult.InvalidOldTemplate.class);
	}

	private static ObjectNode[] stepsInEachOther(int levels) {
		List<ObjectNode> steps = new ArrayList<>();
		StringBuilder index = new StringBuilder("0");
		for (int level = 1; level < levels; level++) {
			steps.add(loop(index.toString()));
			index.append("_0");
		}
		steps.add(method(index.toString(), "tickets.read"));
		return steps.toArray(ObjectNode[]::new);
	}

	private static OldTemplateResult convert(ObjectNode file) {
		return OldTemplateConverter.convert(ConvertedTemplate.bodyOf(file), ConvertedTemplate.EACH_CODE_CORRECT);
	}

	private static ObjectNode withAMethodInEachContainer() {
		return withFromAndTo(
				container(OldTemplateFiles.DESK, "Service Desk", methodOfOpenCelium4("0", "tickets.read")),
				container(OldTemplateFiles.CMDB, "CMDB", methodOfOpenCelium4("0", "objects.read")));
	}

	private static ObjectNode fromConnectorOf(ObjectNode file) {
		return (ObjectNode) file.at("/connection/fromConnector");
	}

	private static ArrayNode operatorsOf(ObjectNode file) {
		return (ArrayNode) fromConnectorOf(file).get("operators");
	}

	private static void assertOnlyAStopScript(ConvertedTemplate converted) {
		assertThat(converted.order()).extracting(ConvertedTemplate::aliasOf).containsExactly("script_1");
		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/script_1");
		assertThat(converted.connectors()).isEmpty();
		assertThat(converted.warnings()).extracting(CheckResponse.Entry::alias, CheckResponse.Entry::code)
			.containsExactly(tuple("script_1", "stop-script"));
	}

	private static void assertInvalidAt(@Nullable String index, ObjectNode file) {
		assertThat(convert(file)).isInstanceOfSatisfying(OldTemplateResult.InvalidOldTemplate.class,
				refusal -> assertThat(refusal.index()).isEqualTo(index));
	}

	private static List<String> aliasesInOrder(ConvertedTemplate converted) {
		List<String> aliases = new ArrayList<>();
		converted.orderWithoutScripts().forEach(entry -> addAliases(entry, aliases));
		return aliases;
	}

	private static void addAliases(Object entry, List<String> aliases) {
		aliases.add(ConvertedTemplate.aliasOf(entry));
		ConvertedTemplate.objectOf(entry).values().forEach(value -> {
			if (value instanceof List<?> inner) {
				inner.forEach(innerEntry -> addAliases(innerEntry, aliases));
			}
		});
	}

	private static List<String> aliasesAfter(String alias, List<?> order) {
		List<String> aliases = order.stream().map(ConvertedTemplate::aliasOf).toList();
		assertThat(aliases).contains(alias);
		return aliases.subList(aliases.indexOf(alias) + 1, aliases.size());
	}

	private static Object orderOf(String json) {
		return WorkflowRequests.fieldsOf("{ \"order\": " + json + " }").get("order");
	}

}
