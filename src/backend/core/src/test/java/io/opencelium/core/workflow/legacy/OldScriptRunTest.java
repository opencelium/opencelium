package io.opencelium.core.workflow.legacy;

import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;
import io.opencelium.execution.script.quickjs.QuickJsScriptEngine;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withVariables;
import static io.opencelium.core.workflow.legacy.ConvertedScript.bindingWith;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@Timeout(60)
class OldScriptRunTest {

	private static final Map<String, String> VALUES_BY_REFERENCE = Map.of("{#tickets_read_1.rs.body.$.id}", "4096",
			"{#tickets_read_1.rs.body.$.name}", "\" Anna \"", "{#tickets_read_1.rs.body.$.team}", "\"blue\"",
			"{#tickets_read_1.rs.body.$.state}", "\"open\"");

	/// Far above the time and the memory that a code of this test needs.
	private static final ScriptLimits LIMITS = new ScriptLimits(30, 64);

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@AutoClose
	private static final QuickJsScriptEngine ENGINE = new QuickJsScriptEngine();

	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWithAResult")
	void theConvertedScriptGivesTheValueOfTheResultVariableWhenTheOldCodeWritesIt(String rule, String old,
			String result) {
		assertThat(resultOf(bindingWith(old))).isEqualTo(JSON.readTree(result));
	}

	static Stream<Arguments> codesWithAResult() {
		return Stream.of(arguments("1 write", "var mem = VAR_0 / 1024;\nRESULT_VAR = mem | 0;", "4"),
				arguments("a second declaration with a value", "var RESULT_VAR = VAR_1.trim();", "\"Anna\""),
				arguments("a second declaration without a value", "var RESULT_VAR;\nRESULT_VAR = VAR_0;", "4096"),
				arguments("a write to a variable of a reference",
						"VAR_1 = VAR_1.trim();\nRESULT_VAR = VAR_1 + VAR_1;", "\"AnnaAnna\""),
				arguments("a comment at the end of the last line", "RESULT_VAR = VAR_0; // the number", "4096"),
				arguments("an object", "RESULT_VAR = { id: VAR_0, names: [ VAR_1.trim() ] };",
						"{ \"id\": 4096, \"names\": [ \"Anna\" ] }"),
				arguments("the method set of a map",
						"var map = new Map();\nmap.set(\"id\", VAR_0);\nRESULT_VAR = map.get(\"id\");", "4096"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "var text = VAR_1;", "if (VAR_0 < 0) {\n  RESULT_VAR = 5;\n}", "// RESULT_VAR = VAR_0;",
			"var RESULT_VAR;" })
	void theConvertedScriptGivesNullWhenTheOldCodeNeverWritesTheResultVariable(String old) {
		assertThat(resultOf(bindingWith(old))).isEqualTo(JSON.readTree("null"));
	}

	@Test
	void theConvertedScriptReadsTheValueOfTheReferenceOfEachVariableWhenTheLinesHaveAnotherSequence() {
		ObjectNode binding = withVariables(bindingWith("RESULT_VAR = [ VAR_0, VAR_1, VAR_2 ];"), """
				//var VAR_2 = #FFCFB5.(response).body.$.id;
				//var VAR_0 = #FFCFB5.(response).body.$.team;
				//var VAR_1 = #FFCFB5.(response).body.$.state;""");

		assertThat(resultOf(binding)).isEqualTo(JSON.readTree("[ \"blue\", \"open\", 4096 ]"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWithCallsOfRef")
	void theConvertedScriptReadsTheValueOfEachReferenceWhenTheOldCodeCallsRef(String rule, String old,
			String result) {
		assertThat(resultOf(bindingWith(old))).isEqualTo(JSON.readTree(result));
	}

	static Stream<Arguments> codesWithCallsOfRef() {
		String team = "ref(\"#FFCFB5.(response).body.$.team\")";
		String state = "ref(\"#FFCFB5.(response).body.$.state\")";
		return Stream.of(
				arguments("2 references", "RESULT_VAR = [ " + state + ", VAR_0, " + team + " ];",
						"[ \"open\", 4096, \"blue\" ]"),
				arguments("1 reference 2 times", "RESULT_VAR = " + team + " + \"-\" + " + team + ";",
						"\"blue-blue\""),
				arguments("a variable with the name of an input", "var REF_0 = 5;\nRESULT_VAR = [ " + team + ", REF_0 ];",
						"[ \"blue\", 5 ]"));
	}

	private static JsonNode resultOf(ObjectNode binding) {
		Map<String, Object> script = ConvertedScript.of(binding, Optional.of(ENGINE));
		ObjectNode values = JSON.createObjectNode();
		ConvertedTemplate.objectOf(script.get("inputs")).forEach((name, reference) -> {
			assertThat(VALUES_BY_REFERENCE).as("the values of the references").containsKey((String) reference);
			values.set(name, JSON.readTree(VALUES_BY_REFERENCE.get(reference)));
		});
		List<InputName> names = values.propertyNames().stream().map(InputName::new).toList();
		ScriptPreparation preparation = ENGINE.prepare((String) script.get("code"), names, LIMITS,
				WaitBudget.withoutALimit());
		assertThat(preparation).as("the preparation of the script").isInstanceOf(ScriptPreparation.Prepared.class);
		ScriptOutcome outcome = ENGINE.run(((ScriptPreparation.Prepared) preparation).script(), ZoneOffset.UTC,
				_ -> Optional.of(values.toString()), () -> false);
		assertThat(outcome).as("the run of the script").isInstanceOf(ScriptOutcome.Returned.class);
		return JSON.readTree(((ScriptOutcome.Returned) outcome).json());
	}

}
