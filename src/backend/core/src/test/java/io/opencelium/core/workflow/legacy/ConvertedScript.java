package io.opencelium.core.workflow.legacy;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import tools.jackson.databind.node.ObjectNode;

import io.opencelium.execution.script.ScriptEngine;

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

	static void assertIsAStopScriptWithTheOldCode(ObjectNode binding, Optional<ScriptEngine> scriptEngine) {
		String stopScript = stopScriptOf(ConvertedTemplate.of(fileWith(binding), scriptEngine));
		String old = binding.at("/enhancement/expertCode").asString();
		assertThat(old.lines()).isNotEmpty()
			.allSatisfy(line -> assertThat(stopScript).as("the stop script").contains("// " + line + "\n"));
		assertThat(stopScript).as("the stop script with only the old code").doesNotContain("return RESULT_VAR;");
	}

	/// The copy into `id` shows that the stop script is only for the other field binding.
	static String stopScriptOf(ConvertedTemplate converted) {
		assertThat(converted.stopScripts()).containsOnlyKeys(TITLE);
		assertThat(converted.warningTuples()).containsExactly(tuple("objects_make_1", TITLE, "stop-script"));
		assertThat(converted.fieldsOfTheBody("objects_make_1")).containsEntry("id", "{#tickets_read_1.rs.body.$.id}");
		return converted.stopScripts().get(TITLE);
	}

}
