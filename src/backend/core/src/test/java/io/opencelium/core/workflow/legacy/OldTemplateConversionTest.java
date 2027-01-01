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
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.httpRequest;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loop;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.webhook;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class OldTemplateConversionTest {

	private static final String STOP_SCRIPT = "stop-script";

	private static final String PART_REMOVED = "part-removed";

	private static final String MARKER = "Marker4711";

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
	void convertPutsAStopScriptBeforeEachNodeWithARequestWhenTheFileHasAMethodAndAnHttpRequest() {
		ObjectNode method = method("0", "tickets.read");
		((ObjectNode) method.at("/request/header")).put("Authorization", "Basic " + MARKER);
		((ObjectNode) method.at("/request/body/fields")).put("password", MARKER);

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method, httpRequest("1", "notify")));

		assertThat(converted.order()).extracting(ConvertedTemplate::aliasOf)
			.containsExactly("script_1", "tickets_read_1", "script_2", "notify_1");
		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/script_1", "/draft/nodes/script_2");
		assertThat(converted.node("tickets_read_1")).doesNotContainKey("request");
		assertThat(converted.node("notify_1")).doesNotContainKey("request");
		assertThat(converted.body().fields().toString()).doesNotContain(MARKER);
	}

	@Test
	void convertGives1WarningForEachStopScriptWhenTheFileHasEachKindOfPartWithoutAnEqualPart() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(
				method("0", "tickets.read").put("jump", MARKER).put("label", MARKER),
				condition("1").put("expression", MARKER), webhook("1_0", MARKER), loop("2").put("expression", MARKER),
				httpRequest("2_0", "notify")).put("description", MARKER));

		// The IF, the LOOP, the jump, the webhook and the script before each of the 2 nodes with a request.
		assertThat(converted.stopScripts()).hasSize(6);
		assertThat(converted.warnings()).extracting(CheckResponse.Entry::code).hasSize(6).containsOnly(STOP_SCRIPT);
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

	@Test
	void convertTakesNoCodeFromTheFileWhenAnOldBodyHasTheKeyOfAScript() {
		ObjectNode method = method("0", "tickets.read");
		((ObjectNode) method.at("/request/body/fields")).putObject("title")
			.putObject("$oc_script")
			.put("code", "return '" + MARKER + "';");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.stopScripts()).hasSize(1);
		assertThat(converted.body().fields().toString()).doesNotContain(MARKER);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("placesOfTheCorrectFile")
	void convertGivesAResultWhenAPartOfTheFileHasAnotherJsonType(String place) {
		for (String value : VALUES_OF_EACH_JSON_TYPE) {
			ObjectNode file = OldTemplateFiles.correct();
			replace(file, place, JSON.readTree(value));

			assertThatCode(() -> {
				if (convert(file) instanceof OldTemplateResult.Converted converted) {
					TemplateFileRules.examine(converted.body(), ConvertedTemplate.EACH_CODE_CORRECT);
				}
			}).as("%s at %s", value, place).doesNotThrowAnyException();
		}
	}

	static Stream<String> placesOfTheCorrectFile() {
		List<String> places = new ArrayList<>();
		addPlaces(OldTemplateFiles.correct(), "", places);
		return places.stream();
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

	private static OldTemplateResult convert(ObjectNode file) {
		return OldTemplateConverter.convert(ConvertedTemplate.bodyOf(file));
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
