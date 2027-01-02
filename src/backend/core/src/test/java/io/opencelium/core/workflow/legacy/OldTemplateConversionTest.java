package io.opencelium.core.workflow.legacy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.check.InvokerCheckRun;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.fixture.OldTemplateFiles;
import io.opencelium.core.workflow.rules.TemplateFileRules;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.container;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.fieldBinding;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.httpRequest;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loop;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loopOver;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.methodOfOpenCelium4;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.webhook;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withEndpoint;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFieldBindings;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFromAndTo;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withHeader;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class OldTemplateConversionTest {

	private static final String STOP_SCRIPT = "stop-script";

	private static final String PART_REMOVED = "part-removed";

	private static final String MARKER = "Marker4711";

	/// The color of the method of a field binding.
	private static final String TARGET = "#9EC798";

	private static final List<String> VALUES_OF_EACH_JSON_TYPE = List.of("null", "true", "5", "-1.5", "\"text\"", "[]",
			"{}", "[ [ 5 ], null, \"text\" ]", "{ \"name\": { \"text\": [] } }");

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{ "connection": {}, "version": "5.3.1" }              | true
			{ "connection": {}, "name": "Old" }                   | true
			{ "connection": {}, "version": "5.3.1", "format": 1 } | false
			{ "connection": {}, "version": "5.3.1", "format": 2 } | false
			{ "version": "5.3.1", "name": "Old" }                 | false
			""")
	void isOldFileIsTrueOnlyWhenTheFileHasAConnectionAndNoFormat(String file, boolean old) {
		assertThat(OldTemplateConverter.isOldFile(ConvertedTemplate.bodyOf((ObjectNode) JSON.readTree(file))))
			.isEqualTo(old);
	}

	@Test
	void convertGivesOnlyTheFieldsOfATemplateFileOfFormat1WhenTheFileIsCorrect() {
		ConvertedTemplate converted = ConvertedTemplate.of(OldTemplateFiles.correct());

		assertThat(converted.body().fields()).containsOnlyKeys("format", "name", "description", "connectors", "draft")
			.containsEntry("format", 1)
			.containsEntry("name", "Tickets to CMDB")
			.containsEntry("description", "Makes a CI for each open ticket.")
			.containsEntry("connectors", Map.of("connector_1", Map.of("invoker", "Service Desk"), "connector_2",
					Map.of("invoker", "CMDB")));
		assertThat(converted.draft()).containsOnlyKeys("nodes", "order");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "4.4", "4.4.1", "4.10", "4.8", "5.0", "5.3.1", "10.0" })
	void convertGivesATemplateFileWhenTheVersionIs4Point4OrLater(String version) {
		ConvertedTemplate converted = ConvertedTemplate.of(OldTemplateFiles.correct().put("version", version));

		assertThat(converted.aliasesOf("operation")).containsExactlyInAnyOrder("tickets_read_1",
				"cmdb_objects_create_1", "tickets_read_2");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "4.3", "4.3.9", "4", "3.10", "3.2.1", "0.9", "", "latest" })
	void convertRefusesTheVersionWhenItIsBelow4Point4OrNoVersion(String version) {
		assertThat(convert(OldTemplateFiles.correct().put("version", version)))
			.isInstanceOf(OldTemplateResult.UnknownVersion.class);
	}

	@Test
	void convertRefusesTheVersionWhenItIsMissing() {
		ObjectNode withoutTheField = OldTemplateFiles.correct();
		withoutTheField.remove("version");

		assertThat(convert(withoutTheField)).isInstanceOf(OldTemplateResult.UnknownVersion.class);
		assertThat(convert(OldTemplateFiles.correct().putNull("version")))
			.isInstanceOf(OldTemplateResult.UnknownVersion.class);
	}

	@Test
	void convertGives1WarningForEachStopScriptWhenTheFileHasEachKindOfPartWithoutAnEqualPart() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(
				method("0", "tickets.read").put("jump", MARKER).put("label", MARKER),
				condition("1").put("expression", MARKER), webhook("1_0", MARKER), loop("2").put("expression", MARKER),
				httpRequest("2_0", "notify")).put("description", MARKER));

		assertThat(converted.stopScripts()).as("the IF, the LOOP, the jump and the webhook").hasSize(4);
		assertThat(converted.warnings()).extracting(CheckResponse.Entry::code).hasSize(4).containsOnly(STOP_SCRIPT);
		converted.stopScripts()
			.keySet()
			.forEach(pointer -> assertThat(converted.warnings()).as("the warning of %s", pointer)
				.filteredOn(warning -> warning.path().equals(pointer) || warning.path().startsWith(pointer + "/"))
				.singleElement()
				.satisfies(warning -> assertThat(warning.alias()).isEqualTo(pointer.split("/")[3])));
		assertThat(converted.warnings()).allSatisfy(warning -> {
			assertThat(warning.message()).isNotBlank().doesNotContain(MARKER);
			assertThat(warning.position()).isNull();
			assertThat(warning.line()).isNull();
		});
	}

	@Test
	void convertNamesTheNodeInPartRemovedOnlyWhenItsDataAggregatorIsNot0() {
		ObjectNode withoutTheField = httpRequest("3", "notify");
		withoutTheField.remove("dataAggregator");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(
				method("0", "tickets.read").put("dataAggregator", 3),
				method("1", "tickets.make").put("dataAggregator", 0), condition("2").put("dataAggregator", 4),
				withoutTheField, method("4", "tickets.close").putNull("dataAggregator")));

		assertThat(converted.warnings()).filteredOn(warning -> PART_REMOVED.equals(warning.code()))
			.allSatisfy(warning -> {
				assertThat(warning.path()).startsWith("/draft/nodes/" + warning.alias());
				assertThat(warning.message()).isNotBlank();
			})
			.extracting(CheckResponse.Entry::alias)
			.containsExactlyInAnyOrder("tickets_read_1", "if_1");
	}

	@Test
	void convertGives100WarningsWhenTheFileHas101StopScripts() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(IntStream.range(0, 101)
			.mapToObj(i -> condition(String.valueOf(i)))
			.toArray(ObjectNode[]::new)));

		assertThat(converted.stopScripts()).hasSize(101);
		assertThat(converted.warnings()).hasSize(100);
	}

	@Test
	void convertGivesTheOperationIdsOfTheConvertedInvokerWhenTheNamesAreTheSame() {
		List<String> names = List.of("GetVM", "cmdb.objects.read", "Get VM/list", "1stCall", "_private", "Über",
				"v".repeat(120));
		SettingReader oneMegabyte = mock(SettingReader.class);
		given(oneMegabyte.integer(InvokerConfig.MAX_SIZE_MB)).willReturn(1);
		List<String> idsOfTheInvoker = InvokerCheckRun.checkService(oneMegabyte)
			.check(oldInvokerWith(names).getBytes(StandardCharsets.UTF_8))
			.invoker()
			.operations()
			.stream()
			.map(Operation::id)
			.toList();

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(IntStream.range(0, names.size())
			.mapToObj(i -> method(String.valueOf(i), names.get(i)))
			.toArray(ObjectNode[]::new)));

		assertThat(idsOfTheInvoker).hasSize(7).contains("cmdb_objects_read");
		assertThat(converted.orderWithoutScripts())
			.extracting(entry -> converted.node(ConvertedTemplate.aliasOf(entry)).get("operation"))
			.containsExactlyElementsOf(idsOfTheInvoker);
	}

	@Test
	void convertLeavesTheErrorToTheRulesOfAnUploadWhenTheFileHasNoMethodOrATooLongName() {
		assertThat(errorsOf(withSteps())).contains(tuple("/draft/nodes", "outside-limits"));
		assertThat(errorsOf(OldTemplateFiles.correct().put("name", "x".repeat(101))))
			.containsExactly(tuple("/name", "outside-limits"));
	}

	@Test
	void convertedFileHasAnErrorForEachStopScriptWhenTheInstallationHasNoScriptService() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(condition("0"), webhook("1", "start.billing")));

		assertThat(TemplateFileRules.examine(converted.body(), Optional.empty()).errors())
			.extracting(error -> error.code().code(), error -> error.alias())
			.containsExactlyInAnyOrder(tuple("script-service-missing", "if_1"),
					tuple("script-service-missing", "script_1"));
	}

	/// An installation without a script service refuses each script.
	@Test
	void convertGivesNoScriptAndNoWarningWhenEachReferenceOfTheFileHasARule() {
		ObjectNode inTheLoop = withFields(
				withEndpoint(method("1_0", "objects.make"), "{url}/objects/{%#FFCFB5.(response).body.$.result[i].id%}"),
				"{ \"title\": \"${title:string}\", \"limit\": \"{{global.limit.max}}\" }");
		ObjectNode file = withSteps(method("0", "tickets.read").put("color", "#FFCFB5"),
				loopOver("1", "i", "#FFCFB5.(response).body.$.result[]"), inTheLoop);

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.node("loop_1")).isEqualTo(Map.of("type", "loop", "items",
				"{#tickets_read_1.rs.body.$.result[*]}"));
		assertThat(converted.node("objects_make_1")).containsEntry("url",
				"{url}/objects/{#tickets_read_1.rs.body.$.result[{#loop_1.index}].id}");
		assertThat(converted.warnings()).isEmpty();
		assertThat(TemplateFileRules.examine(converted.body(), Optional.empty()).errors()).isEmpty();
	}

	/// A save accepts each of these codes and the expression, so no error of a save shows their place.
	@ParameterizedTest(name = "{0}")
	@MethodSource("requestsWithCode")
	void convertTakesNoCodeFromTheFileWhenAValueOfTheRequestHasTheKeyOfAScriptOrOfAnExpression(String place,
			ObjectNode method, String pointer) {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.stopScripts()).containsOnlyKeys(pointer);
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	static Stream<Arguments> requestsWithCode() {
		String script = "{ \"$oc_script\": { \"code\": \"return '" + MARKER + "';\" } }";
		String expression = "{ \"$oc_expr\": \"'" + MARKER + "'\" }";
		ObjectNode withAScriptAsTheUrl = method("0", "tickets.read");
		((ObjectNode) withAScriptAsTheUrl.get("request")).set("endpoint", JSON.readTree(script));
		String node = "/draft/nodes/tickets_read_1";
		return Stream.of(
				arguments("a script in a field of the body",
						withFields(method("0", "tickets.read"), "{ \"title\": " + script + " }"),
						node + "/request/body/title"),
				arguments("a script as the full body", withFields(method("0", "tickets.read"), script),
						node + "/request/body"),
				arguments("a script in a header",
						withHeader(method("0", "tickets.read"), "{ \"X-Title\": " + script + " }"),
						node + "/request/header/X-Title"),
				arguments("a script as the URL", withAScriptAsTheUrl, node + "/url"),
				arguments("an expression in a field of the body",
						withFields(method("0", "tickets.read"), "{ \"title\": " + expression + " }"),
						node + "/request/body/title"));
	}

	/// The error names no step, because the binding names none.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[ { \"color\": \"#0000AA\", \"type\": \"request\", \"field\": \"body.$.limit\" } ]",
			"[ { \"color\": null, \"type\": \"request\", \"field\": \"body.$.limit\" } ]", "[]", "null" })
	void convertRefusesTheFileWithoutAnIndexWhenAFieldBindingNamesNoKnownMethod(String to) {
		ObjectNode binding = fieldBinding("#0000AA", "body.$.limit");
		binding.set("to", JSON.readTree(to));

		assertThat(convert(withFieldBindings(OldTemplateFiles.correct(), binding)))
			.isEqualTo(new OldTemplateResult.InvalidOldTemplate(null));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bindingsWithoutAFieldOfTheBody")
	void convertRefusesTheFileAndNamesTheIndexOfTheMethodWhenAFieldBindingNamesNoFieldOfItsBody(String rule,
			ObjectNode method, ObjectNode binding) {
		ObjectNode file = withSteps(method("0", "tickets.read").put("color", "#FFCFB5"), method);

		assertThat(convert(withFieldBindings(file, binding)))
			.isEqualTo(new OldTemplateResult.InvalidOldTemplate("1"));
	}

	static Stream<Arguments> bindingsWithoutAFieldOfTheBody() {
		ObjectNode withAListAsTheBody = aTarget();
		((ObjectNode) withAListAsTheBody.at("/request/body")).put("type", "array");
		ObjectNode ofAResponse = fieldBinding(TARGET, "body.$.title");
		((ObjectNode) ofAResponse.at("/to/0")).put("type", "response");
		return Stream.of(arguments("an unknown name", aTarget(), fieldBinding(TARGET, "body.$.other")),
				arguments("an unknown name in an object", aTarget(), fieldBinding(TARGET, "body.$.params.other")),
				arguments("an element after the end of the list", aTarget(),
						fieldBinding(TARGET, "body.$.items[5].id")),
				arguments("a body with no name", withFields(aTarget(), "{}"), fieldBinding(TARGET, "body.$.title")),
				arguments("each element of a body that is no list", aTarget(), fieldBinding(TARGET, "body.$.[*].id")),
				arguments("an unknown name in an element of a list as the body", withAListAsTheBody,
						fieldBinding(TARGET, "body.$.[0].other")),
				arguments("a header", aTarget(), fieldBinding(TARGET, "header.$.Accept")),
				arguments("a field of the response", aTarget(), ofAResponse));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("bindingsIntoADamagedMethod")
	void convertRefusesTheFileAsIncompleteAndNamesTheStepWhenAFieldBindingFillsAMethodWithoutABodyOrItsFields(
			String damage, String field, ObjectNode method) {
		ObjectNode file = withSteps(method("0", "tickets.read").put("color", "#FFCFB5"), method);

		assertThat(convert(withFieldBindings(file, fieldBinding(TARGET, field))))
			.isEqualTo(new OldTemplateResult.IncompleteOldTemplate("1", "tickets.make"));
	}

	static Stream<Arguments> bindingsIntoADamagedMethod() {
		ObjectNode withoutTheFieldBody = aTarget();
		((ObjectNode) withoutTheFieldBody.get("request")).remove("body");
		ObjectNode withoutTheFieldFields = aTarget();
		((ObjectNode) withoutTheFieldFields.at("/request/body")).remove("fields");
		ObjectNode withNullInEachField = aTarget();
		((ObjectNode) withNullInEachField.at("/request/body")).putNull("type")
			.putNull("format")
			.putNull("data")
			.putNull("fields");
		return Stream.of(arguments("null as the body", "body.$.title", OldTemplateFiles.withoutABody(aTarget())),
				arguments("null as the body", "body.$.[0].id", OldTemplateFiles.withoutABody(aTarget())),
				arguments("no body", "body.$.title", withoutTheFieldBody),
				arguments("null as the fields", "body.$.title", withFields(aTarget(), "null")),
				arguments("null as the fields", "body.$.[*].id", withFields(aTarget(), "null")),
				arguments("null in each part of the body", "body.$.title", withNullInEachField),
				arguments("no fields", "body.$.title", withoutTheFieldFields));
	}

	/// In OpenCelium 4, 2 steps can have the same index.
	@Test
	void convertNamesTheLabelOfTheStepWhenTheMethodWithoutABodyHasOne() {
		ObjectNode from = container(OldTemplateFiles.DESK, "Service Desk",
				methodOfOpenCelium4("0", "tickets.read").put("color", "#FFCFB5"));
		ObjectNode to = container(OldTemplateFiles.CMDB, "CMDB", OldTemplateFiles
			.withoutABody(methodOfOpenCelium4("0", "objects.make").put("color", TARGET).put("label", "Make the object")));

		assertThat(convert(withFieldBindings(withFromAndTo(from, to), fieldBinding(TARGET, "body.$.title"))))
			.isEqualTo(new OldTemplateResult.IncompleteOldTemplate("0", "Make the object"));
	}

	private static ObjectNode aTarget() {
		return withFields(method("1", "tickets.make").put("color", TARGET), """
				{ "title": "New", "params": { "sort": "id" }, "items": [ { "id": 5 } ] }""");
	}

	/// Also the file without a field binding: an incorrect part of the target can refuse the other file too early.
	@ParameterizedTest(name = "{1}, with a field binding and references: {0}")
	@MethodSource("placesOfTheCorrectFiles")
	void convertGivesAResultWhenAPartOfTheFileHasAnotherJsonType(boolean withReferences, String place) {
		for (String value : VALUES_OF_EACH_JSON_TYPE) {
			ObjectNode file = withReferences ? correctWithAFieldBindingAndReferences() : OldTemplateFiles.correct();
			replace(file, place, JSON.readTree(value));

			assertThatCode(() -> {
				if (convert(file) instanceof OldTemplateResult.Converted converted) {
					TemplateFileRules.examine(converted.body(), ConvertedTemplate.EACH_CODE_CORRECT);
				}
			}).as("%s at %s", value, place).doesNotThrowAnyException();
		}
	}

	static Stream<Arguments> placesOfTheCorrectFiles() {
		List<String> places = new ArrayList<>();
		addPlaces(OldTemplateFiles.correct(), "", places);
		List<String> placesWithReferences = new ArrayList<>();
		addPlaces(correctWithAFieldBindingAndReferences(), "", placesWithReferences);
		return Stream.concat(places.stream().map(place -> arguments(false, place)),
				placesWithReferences.stream().map(place -> arguments(true, place)));
	}

	/// The LOOP of the correct file goes through a list of the first method.
	private static ObjectNode correctWithAFieldBindingAndReferences() {
		ObjectNode file = OldTemplateFiles.correct();
		withFields(withEndpoint((ObjectNode) file.at("/connection/fromConnector/methods/2"),
				"{url}/tickets/{%#FFCFB5.(response).body.$.result[i].id%}?id={%#9EC798.(response).body.$.id%}"),
				"{ \"title\": \"${title:string}\", \"limit\": \"{{global.limit.max}}\" }");
		((ObjectNode) file.at("/connection/fromConnector/methods/0")).put("color", "#FFCFB5");
		((ObjectNode) file.at("/connection/fromConnector/methods/1")).put("color", TARGET);
		return withFieldBindings(file, fieldBinding(TARGET, "body.$.limit"));
	}

	/// A log line can show the text of a record.
	@Test
	void convertGivesResultsWithoutAValueOfTheFileInTheirTextFormWhenItConvertsAndRefuses() {
		ObjectNode correct = withSteps(method("0", MARKER).put("label", MARKER),
				condition("1").put("expression", MARKER)).put("name", MARKER)
			.put("description", MARKER);
		ObjectNode withAnIncorrectIndex = withSteps(method(MARKER, "tickets.read"));

		OldTemplateResult converted = convert(correct);
		OldTemplateResult refused = convert(withAnIncorrectIndex);

		assertThat(converted).isInstanceOf(OldTemplateResult.Converted.class);
		assertThat(converted.toString()).doesNotContain(MARKER);
		assertThat(refused).isEqualTo(new OldTemplateResult.InvalidOldTemplate(MARKER));
		assertThat(refused.toString()).doesNotContain(MARKER);
	}

	@Test
	void convertGivesTheRefusalOfADamagedFileWithoutTheIndexAndTheStepInItsTextFormWhenAMethodHasNoBody() {
		ObjectNode file = withSteps(OldTemplateFiles
			.withoutABody(method("4711", "tickets.make").put("color", TARGET).put("label", MARKER)));

		OldTemplateResult refused = convert(withFieldBindings(file, fieldBinding(TARGET, "body.$.title")));

		assertThat(refused).isEqualTo(new OldTemplateResult.IncompleteOldTemplate("4711", MARKER));
		assertThat(refused.toString()).doesNotContain("4711");
	}

	private static OldTemplateResult convert(ObjectNode file) {
		return OldTemplateConverter.convert(ConvertedTemplate.bodyOf(file), ConvertedTemplate.EACH_CODE_CORRECT);
	}

	private static List<Tuple> errorsOf(ObjectNode file) {
		OldTemplateResult result = convert(file);
		assertThat(result).isInstanceOf(OldTemplateResult.Converted.class);
		WorkflowBody body = ((OldTemplateResult.Converted) result).body();
		return TemplateFileRules.examine(body, ConvertedTemplate.EACH_CODE_CORRECT)
			.errors()
			.stream()
			.map(error -> tuple(error.path(), error.code().code()))
			.toList();
	}

	private static String oldInvokerWith(List<String> operationNames) {
		return """
				<invoker>
				  <name>Old Desk</name>
				  <requiredData>
				    <item name="url" type="string" visibility="public"/>
				  </requiredData>
				  <operations>
				%s  </operations>
				</invoker>
				""".formatted(operationNames.stream().map(name -> """
				    <operation name="%s" type="">
				      <request><method>GET</method><endpoint>{url}/api</endpoint></request>
				      <response><success status="200"/><fail status="401"/></response>
				    </operation>
				""".formatted(name)).collect(Collectors.joining()));
	}

	private static void addPlaces(JsonNode node, String pointer, List<String> places) {
		switch (node) {
			case ObjectNode object -> object.properties().forEach(field -> {
				places.add(pointer + "/" + field.getKey());
				addPlaces(field.getValue(), pointer + "/" + field.getKey(), places);
			});
			case ArrayNode array -> IntStream.range(0, array.size()).forEach(i -> {
				places.add(pointer + "/" + i);
				addPlaces(array.get(i), pointer + "/" + i, places);
			});
			default -> {
			}
		}
	}

	private static void replace(ObjectNode file, String place, JsonNode value) {
		int lastStep = place.lastIndexOf('/') + 1;
		switch (file.at(place.substring(0, lastStep - 1))) {
			case ObjectNode object -> object.set(place.substring(lastStep), value);
			case ArrayNode array -> array.set(Integer.parseInt(place.substring(lastStep)), value);
			case JsonNode other -> throw new IllegalArgumentException("No part has the place " + place + ": " + other);
		}
	}

}
