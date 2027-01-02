package io.opencelium.core.workflow.legacy;

import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.COPY;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.fieldBindingFrom;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFieldBindings;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

final class ConvertedScript {

	static final String TITLE = "/draft/nodes/objects_make_1/request/body/title";

	private static final String TARGET = "#9EC798";

	private static final String FIELD = "body.$.title";

	private static final String ID = "#FFCFB5.(response).body.$.id";

	private static final String NAME = "#FFCFB5.(response).body.$.name";

	/// Far above the time and the memory that a code of these tests needs.
	private static final ScriptLimits LIMITS = new ScriptLimits(30, 64);

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private ConvertedScript() {
	}

	static ObjectNode bindingWith(String code) {
		return bindingFrom(List.of(ID, NAME), code);
	}

	static ObjectNode bindingFrom(List<String> references, String code) {
		return fieldBindingFrom(references, TARGET, FIELD, code);
	}

	static ObjectNode fileWith(ObjectNode binding) {
		return withFieldBindings(
				withSteps(method("0", "tickets.read").put("color", "#FFCFB5"),
						withFields(method("1", "objects.make").put("color", TARGET), "{ \"title\": \"New\", \"id\": 5 }")),
				binding, fieldBindingFrom(List.of(ID), TARGET, "body.$.id", COPY));
	}

	static Map<String, Object> of(ObjectNode binding, Optional<ScriptEngine> scriptEngine) {
		ConvertedTemplate converted = ConvertedTemplate.of(fileWith(binding), scriptEngine);
		assertThat(converted.scripts()).containsOnlyKeys(TITLE);
		assertThat(converted.warnings()).isEmpty();
		return converted.scripts().get(TITLE);
	}

	/// Each input of the script must be a reference, and `valuesByReference` has its JSON value.
	static JsonNode resultOf(Map<String, Object> script, Map<String, String> valuesByReference, RunScriptEngine engine) {
		ObjectNode values = JSON.createObjectNode();
		ConvertedTemplate.objectOf(script.get("inputs")).forEach((name, reference) -> {
			assertThat(valuesByReference).as("the values of the references").containsKey((String) reference);
			values.set(name, JSON.readTree(valuesByReference.get(reference)));
		});
		List<InputName> names = values.propertyNames().stream().map(InputName::new).toList();
		ScriptPreparation preparation = engine.prepare((String) script.get("code"), names, LIMITS,
				WaitBudget.withoutALimit());
		assertThat(preparation).as("the preparation of the script").isInstanceOf(ScriptPreparation.Prepared.class);
		ScriptOutcome outcome = engine.run(((ScriptPreparation.Prepared) preparation).script(), ZoneOffset.UTC,
				_ -> Optional.of(values.toString()), () -> false);
		assertThat(outcome).as("the run of the script").isInstanceOf(ScriptOutcome.Returned.class);
		return JSON.readTree(((ScriptOutcome.Returned) outcome).json());
	}

	static void assertIsAStopScriptWithTheOldCode(ObjectNode binding, Optional<ScriptEngine> scriptEngine) {
		String stopScript = stopScriptOf(ConvertedTemplate.of(fileWith(binding), scriptEngine));
		String old = binding.at("/enhancement/expertCode").asString();
		assertThat(old.lines()).isNotEmpty()
			.allSatisfy(line -> assertThat(stopScript).as("the stop script").contains("// " + line + "\n"));
		assertThat(stopScript).as("the stop script with only the old code").doesNotContain("return RESULT_VAR;");
	}

	static String causeOf(ObjectNode binding, Optional<ScriptEngine> scriptEngine) {
		ConvertedTemplate converted = ConvertedTemplate.of(fileWith(binding), scriptEngine);
		assertThat(converted.causes()).as("the causes").containsOnlyKeys(TITLE);
		return converted.causes().get(TITLE);
	}

	/// The copy into `id` shows that the stop script is only for the other field binding.
	static String stopScriptOf(ConvertedTemplate converted) {
		assertThat(converted.stopScripts()).containsOnlyKeys(TITLE);
		assertThat(converted.warningTuples()).containsExactly(tuple("objects_make_1", TITLE, "stop-script"));
		assertThat(converted.fieldsOfTheBody("objects_make_1")).containsEntry("id", "{#tickets_read_1.rs.body.$.id}");
		return converted.stopScripts().get(TITLE);
	}

}
