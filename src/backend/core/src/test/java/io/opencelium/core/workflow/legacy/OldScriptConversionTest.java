package io.opencelium.core.workflow.legacy;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.StopScripts;
import io.opencelium.core.workflow.rules.TemplateFileRules;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withLanguage;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withVariables;
import static io.opencelium.core.workflow.legacy.ConvertedScript.TITLE;
import static io.opencelium.core.workflow.legacy.ConvertedScript.bindingFrom;
import static io.opencelium.core.workflow.legacy.ConvertedScript.bindingWith;
import static io.opencelium.core.workflow.legacy.ConvertedScript.fileWith;
import static io.opencelium.core.workflow.legacy.ConvertedTemplate.EACH_CODE_CORRECT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class OldScriptConversionTest {

	@Test
	void convertGivesTheOldCodeBetweenItsDeclarationAndItsReturnWhenAFieldBindingHasJavaScriptCode() {
		Map<String, Object> script = ConvertedScript.of(bindingFrom(List.of("#FFCFB5.(response).body.$.memory"),
				"var mem = VAR_0 / 1024;\nRESULT_VAR = mem | 0;"), EACH_CODE_CORRECT);

		assertThat(script).isEqualTo(WorkflowRequests.fieldsOf("""
				{ "inputs": { "VAR_0": "{#tickets_read_1.rs.body.$.memory}" },
				  "code": "var RESULT_VAR = null;\\nvar mem = VAR_0 / 1024;\\nRESULT_VAR = mem | 0;\\nreturn RESULT_VAR;" }
				"""));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("listsOfTheVariables")
	void convertGives1InputForEachVariableWhenTheListOfTheVariablesHasOrHasNoLineForThem(String rule,
			@Nullable String variables, String inputs) {
		Map<String, Object> script = ConvertedScript
			.of(withVariables(bindingWith("RESULT_VAR = VAR_0 + 1;"), variables), EACH_CODE_CORRECT);

		assertThat(script).containsEntry("inputs", WorkflowRequests.fieldsOf(inputs))
			.containsEntry("code", "var RESULT_VAR = null;\nRESULT_VAR = VAR_0 + 1;\nreturn RESULT_VAR;");
	}

	static Stream<Arguments> listsOfTheVariables() {
		String result = "//var RESULT_VAR = #9EC798.(request).body.$.title;";
		String ofTheListFrom = """
				{ "VAR_0": "{#tickets_read_1.rs.body.$.id}", "VAR_1": "{#tickets_read_1.rs.body.$.name}" }""";
		return Stream.of(arguments("1 line", result + "\n//var VAR_0 = #FFCFB5.(response).body.$.team;",
				"{ \"VAR_0\": \"{#tickets_read_1.rs.body.$.team}\" }"),
				arguments("2 lines in another sequence",
						result + "\n//var VAR_1 = #FFCFB5.(response).body.$.state;\n//var VAR_0 = #FFCFB5.(response).status;",
						"{ \"VAR_0\": \"{#tickets_read_1.rs.status}\", \"VAR_1\": \"{#tickets_read_1.rs.body.$.state}\" }"),
				arguments("2 lines for 1 variable, of which the old engine reads the last one",
						"//var VAR_0 = #FFCFB5.(response).body.$.id;\n//var VAR_0 = #FFCFB5.(response).body.$.team;",
						"{ \"VAR_0\": \"{#tickets_read_1.rs.body.$.team}\" }"),
				arguments("a global variable and a webhook value",
						"//var VAR_0 = {{global.limit.max}};\n//var VAR_1 = ${ticketId:string};", """
								{ "VAR_0": "{#global.limit.$.max}",
								  "VAR_1": {
								    "$oc_expr": "text({#webhook.body.$.ticketId} orElse {#webhook.query.$.ticketId})" } }"""),
				arguments("only the line of the result", result, ofTheListFrom),
				arguments("a blank list", " \n", ofTheListFrom), arguments("null", null, ofTheListFrom));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWithACallOfRef")
	void convertGivesTheNameOfANewInputInPlaceOfRefWhenItsCallHasOnlyATypedText(String place, String old,
			String code) {
		Map<String, Object> script = ConvertedScript.of(bindingWith(old), EACH_CODE_CORRECT);

		assertThat(script).isEqualTo(Map.of("inputs",
				Map.of("VAR_0", "{#tickets_read_1.rs.body.$.id}", "VAR_1", "{#tickets_read_1.rs.body.$.name}", "REF_0",
						"{#tickets_read_1.rs.body.$.team}"),
				"code", code));
	}

	static Stream<Arguments> codesWithACallOfRef() {
		return Stream.of(
				arguments("in the code", "RESULT_VAR = VAR_0 + ref(\"#FFCFB5.(response).body.$.team\");",
						"var RESULT_VAR = null;\nRESULT_VAR = VAR_0 + REF_0;\nreturn RESULT_VAR;"),
				arguments("in a comment",
						"// before: ref(\"#FFCFB5.(response).body.$.team\")\nRESULT_VAR = VAR_0 + VAR_1;",
						"var RESULT_VAR = null;\n// before: REF_0\nRESULT_VAR = VAR_0 + VAR_1;\nreturn RESULT_VAR;"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWithoutAChange")
	void convertKeepsTheOldCodeWhenItCallsNoFunctionOfTheOldEngine(String rule, String old) {
		Map<String, Object> script = ConvertedScript.of(bindingWith(old), EACH_CODE_CORRECT);

		assertThat(script).containsEntry("code",
				"var RESULT_VAR = null;\n<old>\nreturn RESULT_VAR;".replace("<old>", old));
		assertThat(ConvertedTemplate.objectOf(script.get("inputs"))).containsOnlyKeys("VAR_0", "VAR_1");
	}

	static Stream<Arguments> codesWithoutAChange() {
		return Stream.of(
				arguments("a method with the name set",
						"var map = new Map();\nmap.set(\"id\", VAR_0);\nRESULT_VAR = map.get(\"id\");"),
				arguments("a method with the name ref",
						"RESULT_VAR = VAR_0.ref(\"#FFCFB5.(response).body.$.team\");"),
				arguments("names that end with set and ref", """
						function offset(n) { return n + 1; }
						function href(text) { return text; }
						RESULT_VAR = offset(VAR_0) + href("#FFCFB5.(response).body.$.team");"""),
				arguments("an input in a condition and a method of an input",
						"if (VAR_0) {\n  RESULT_VAR = VAR_1.trim();\n}"),
				arguments("the class Set", "RESULT_VAR = new Set([ VAR_0, VAR_1 ]).size;"),
				arguments("line ends with a carriage return, and tabs", "if (VAR_0) {\r\n\tRESULT_VAR = VAR_1;\r\n}"),
				arguments("the start of a reference of a workflow", "RESULT_VAR = \"see {#draft}\" + VAR_0;"),
				arguments("the last line of a stop script",
						"throw new Error('Not converted: code. Replace this script.');"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "set(\"limit\", VAR_0);\nRESULT_VAR = VAR_0;",
			"// set(\"limit\", 5)\nRESULT_VAR = VAR_0 + 1;", "RESULT_VAR = ref(VAR_1);", "RESULT_VAR = ref();",
			"RESULT_VAR = ref(\"#FFCFB5.(response).body.$.\" + VAR_1);",
			"RESULT_VAR = ref('#FFCFB5.(response).body.$.team');",
			"RESULT_VAR = ref(\"#00AA11.(response).body.$.team\");" })
	void convertGivesAStopScriptWithTheOldCodeWhenACallOfTheOldEngineHasNoRule(String old) {
		ConvertedScript.assertIsAStopScriptWithTheOldCode(bindingWith(old), EACH_CODE_CORRECT);
	}

	/// The old engine gives the code a global variable as a function. An input is a JSON value, which no code can call.
	@Test
	void convertGivesAStopScriptWithTheOldCodeWhenItCallsTheVariableOfAReference() {
		ConvertedScript.assertIsAStopScriptWithTheOldCode(
				withVariables(bindingWith("RESULT_VAR = VAR_1(VAR_0, 'dd.MM');"), """
						//var RESULT_VAR = #9EC798.(request).body.$.title;
						//var VAR_0 = #FFCFB5.(response).body.$.id;
						//var VAR_1 = {{global.formatDate}};"""),
				EACH_CODE_CORRECT);
	}

	/// The list `from` can name another reference than such a line.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "// var VAR_0 = #FFCFB5.(response).body.$.team;",
			"//var VAR_0 = #FFCFB5.(response).body.$.id;\n// var VAR_1 = #FFCFB5.(response).body.$.team;",
			"//var RESULT_VAR = #9EC798.(request).body.$.title; //var VAR_0 = #FFCFB5.(response).body.$.team;",
			"//var VAR_0 = #FFCFB5.(response).body.$.id; //var VAR_1 = #FFCFB5.(response).body.$.team;",
			"//var total = #FFCFB5.(response).body.$.team;" })
	void convertGivesAStopScriptWithTheOldCodeWhenALineNamesAVariableInAnotherForm(String variables) {
		ConvertedScript.assertIsAStopScriptWithTheOldCode(
				withVariables(bindingWith("RESULT_VAR = VAR_0 + VAR_1;"), variables), EACH_CODE_CORRECT);
	}

	@Test
	void convertGivesAStopScriptWithItsCauseWhenTheScriptIsAPythonScript() {
		ConvertedTemplate converted = ConvertedTemplate
			.of(fileWith(withLanguage(bindingWith("RESULT_VAR = VAR_0.strip()"), "python3")), EACH_CODE_CORRECT);

		String code = ConvertedScript.stopScriptOf(converted);
		assertThat(code).startsWith("// RESULT_VAR = VAR_0.strip()\n");
		assertThat(StopScripts.commentOf(code)).containsExactlyInAnyOrder("// RESULT_VAR = VAR_0.strip()",
				"// VAR_0 = #FFCFB5.(response).body.$.id", "// VAR_1 = #FFCFB5.(response).body.$.name",
				"// #FFCFB5: tickets_read_1");
		assertThat(StopScripts.lastLineOf(code)).isEqualTo(StopScripts.lastLine("other-language"));
	}

	/// The code is also correct JavaScript, so no check of the code finds the other language.
	@ParameterizedTest(name = "{0}")
	@MethodSource("bindingsWithoutTheLanguageJs")
	void convertGivesAStopScriptWithTheOldCodeWhenTheLanguageOfTheScriptIsNotJs(String language,
			ObjectNode binding) {
		ConvertedScript.assertIsAStopScriptWithTheOldCode(binding, EACH_CODE_CORRECT);
	}

	static Stream<Arguments> bindingsWithoutTheLanguageJs() {
		String code = "text = VAR_0\nRESULT_VAR = text + 1";
		ObjectNode withoutTheField = bindingWith(code);
		((ObjectNode) withoutTheField.get("enhancement")).remove("language");
		return Stream.of(arguments("python2", withLanguage(bindingWith(code), "python2")),
				arguments("python3", withLanguage(bindingWith(code), "python3")),
				arguments("ruby", withLanguage(bindingWith(code), "ruby")),
				arguments("null", withLanguage(bindingWith(code), null)), arguments("no language", withoutTheField));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("codesWithoutARule")
	void convertGivesTheCauseOfTheCodeWhenTheOldCodeHasNoRule(String cause, String rule, ObjectNode binding) {
		assertThat(ConvertedScript.causeOf(binding, EACH_CODE_CORRECT)).isEqualTo(cause);
	}

	static Stream<Arguments> codesWithoutARule() {
		String code = "RESULT_VAR = VAR_0 + VAR_1;";
		ObjectNode withoutALanguage = bindingWith(code);
		((ObjectNode) withoutALanguage.get("enhancement")).remove("language");
		return Stream.of(
				arguments("global-variable-write", "set", bindingWith("set(\"limit\", VAR_0);\nRESULT_VAR = VAR_1;")),
				arguments("other-language", "ruby", withLanguage(bindingWith(code), "ruby")),
				arguments("other-language", "null as the language", withLanguage(bindingWith(code), null)),
				arguments("other-language", "no language", withoutALanguage),
				arguments("unknown-source", "an unknown color in ref",
						bindingWith("RESULT_VAR = ref(\"#00AA11.(response).body.$.team\");")),
				arguments("unknown-round", "an unknown letter in ref",
						bindingWith("RESULT_VAR = ref(\"#FFCFB5.(response).body.$.result[x].id\");")),
				arguments("code", "ref with a variable", bindingWith("RESULT_VAR = ref(VAR_1);")),
				arguments("code", "ref without a text", bindingWith("RESULT_VAR = ref();")),
				arguments("code", "ref with other quotes",
						bindingWith("RESULT_VAR = ref('#FFCFB5.(response).body.$.team');")),
				arguments("code", "ref with a part of a text",
						bindingWith("RESULT_VAR = ref(\"#FFCFB5.(response).body.$.\" + VAR_1);")),
				arguments("code", "a call of a global variable",
						withVariables(bindingWith("RESULT_VAR = VAR_1(VAR_0, 'dd.MM');"), """
								//var VAR_0 = #FFCFB5.(response).body.$.id;
								//var VAR_1 = {{global.formatDate}};""")),
				arguments("code", "a line with a space",
						withVariables(bindingWith(code), "// var VAR_0 = #FFCFB5.(response).body.$.team;")),
				arguments("code", "a line with another name",
						withVariables(bindingWith(code), "//var total = #FFCFB5.(response).body.$.team;")));
	}

	/// A stop script is a script too, so a repair changes nothing for such an installation.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "RESULT_VAR = VAR_0 + 1;", "RESULT_VAR = ;" })
	void convertKeepsTheScriptAndTheRulesOfAnUploadNameItsPathWhenTheInstallationHasNoScriptEngine(String old) {
		OldTemplateResult result = OldTemplateConverter.convert(ConvertedTemplate.bodyOf(fileWith(bindingWith(old))),
				Optional.empty());

		assertThat(result).isInstanceOfSatisfying(OldTemplateResult.Converted.class, converted -> {
			assertThat(new ConvertedTemplate(converted.body(), converted.warnings()).scripts())
				.containsOnlyKeys(TITLE)
				.extractingByKey(TITLE)
				.extracting(script -> script.get("code"))
				.isEqualTo("var RESULT_VAR = null;\n<old>\nreturn RESULT_VAR;".replace("<old>", old));
			assertThat(TemplateFileRules.examine(converted.body(), Optional.empty()).errors())
				.extracting(error -> error.path(), error -> error.code().code())
				.containsExactly(tuple(TITLE + "/$oc_script/code", "script-service-missing"));
		});
	}

}
