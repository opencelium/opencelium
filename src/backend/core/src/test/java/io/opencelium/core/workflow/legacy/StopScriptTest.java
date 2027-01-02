package io.opencelium.core.workflow.legacy;

import java.nio.charset.StandardCharsets;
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
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.StopScripts;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;
import io.opencelium.execution.script.quickjs.QuickJsScriptEngine;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.fieldBinding;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.fieldBindingFrom;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loop;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.webhook;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFieldBindings;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withHeader;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withLanguage;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withVariables;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// With the real script engine, because only it reads the code as a run does.
@Timeout(60)
class StopScriptTest {

	private static final int MAX_CHARACTERS = 50_000;

	private static final String CONDITION = "/draft/nodes/if_1/condition";

	private static final String ITEMS = "/draft/nodes/loop_1/items";

	private static final String MARKER = "Marker4711";

	/// Far above the time and the memory that a stop script needs.
	private static final ScriptLimits LIMITS = new ScriptLimits(30, 64);

	/// The script engine gives no message of an error, because it can hold a value of a run.
	private static final String WITH_THE_MESSAGE_AS_THE_RESULT = """
			try {
			  (() => {
			%s
			  })();
			} catch (error) {
			  return error.message;
			}
			return 'The code stops with no error.';
			""";

	@AutoClose
	private static final QuickJsScriptEngine ENGINE = new QuickJsScriptEngine();

	@Test
	void eachStopScriptIsCorrectAndStopsWithAnErrorWhenTheFileHasEachKindOfStepAndOfRefusedPart() {
		ConvertedTemplate converted = ConvertedTemplate.of(withEachKindOfStepAndOfRefusedPart());

		assertThat(converted.stopScripts()).hasSize(10)
			.containsKeys("/draft/nodes/objects_read_1/request/body", "/draft/nodes/objects_make_1/request/body/id",
					"/draft/nodes/objects_make_1/request/body/params")
			.allSatisfy((_, code) -> assertStopsWithAnError(code));
	}

	@Test
	void theLastLineOfEachStopScriptHasTheCauseOfItsWarningWhenTheFileHasEachKindOfStepAndOfRefusedPart() {
		ConvertedTemplate converted = ConvertedTemplate.of(withEachKindOfStepAndOfRefusedPart());

		Map<String, String> codes = converted.stopScripts();
		assertThat(converted.openPlacesInAResponse()).hasSize(10).allSatisfy(warning -> {
			String path = (String) warning.get("path");
			String cause = (String) warning.get("cause");
			assertThat(warning).isEqualTo(StopScripts.warning((String) warning.get("alias"), path, cause));
			assertThat(StopScripts.lastLineOf(codes.get(path))).as("the last line at %s", path)
				.isEqualTo(StopScripts.lastLine(cause));
		});
	}

	/// The first code is correct JavaScript, so it gets a converted script. The second one is a comment of a stop script.
	@Test
	void onlyTheLastLineOfAStopScriptNamesAnOpenPlaceWhenTheOldCodeHasTheSameLine() {
		String old = StopScripts.lastLine("jump");
		ObjectNode file = withSteps(method("0", "tickets.read").put("color", "#FFCFB5"),
				withFields(method("1", "objects.make").put("color", "#9EC798"),
						"{ \"title\": \"a\", \"note\": \"b\" }"));

		ConvertedTemplate converted = ConvertedTemplate.of(
				withFieldBindings(file, fieldBinding("#9EC798", "body.$.title", old),
						withLanguage(fieldBinding("#9EC798", "body.$.note", old), "python3")),
				Optional.of(ENGINE));

		String note = "/draft/nodes/objects_make_1/request/body/note";
		assertThat(converted.scripts()).containsOnlyKeys("/draft/nodes/objects_make_1/request/body/title", note);
		assertThat(converted.scripts().get(note).get("code")).asString().startsWith("// " + old + "\n");
		assertThat(converted.openPlacesInAResponse()).singleElement()
			.satisfies(warning -> assertThat(warning).containsEntry("path", note)
				.containsKey("cause")
				.doesNotContainEntry("cause", "jump"));
	}

	private static ObjectNode withEachKindOfStepAndOfRefusedPart() {
		ObjectNode withATypedCredential = withHeader(method("2_0", "tickets.make"),
				"{ \"Authorization\": \"Basic " + MARKER + "\" }");
		ObjectNode withAnXmlBody = method("5", "objects.read");
		((ObjectNode) withAnXmlBody.at("/request/body")).put("format", "xml");
		ObjectNode withAReferenceAndARefusedKey = withFields(method("6", "objects.make"), """
				{ "id": "#00AA11.(response).body.$.id", "params": { "$oc_note": "a" } }""");
		return withSteps(method("0", "tickets.read").put("jump", "1"), condition("1"),
				webhook("1_0", "start.billing"), loop("2"), withATypedCredential,
				method("3", "files.copy").put("methodType", "FTP"), condition("4").put("type", "switch"),
				withAnXmlBody, withAReferenceAndARefusedKey);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\n", "\r", "\u2028", "\u2029" })
	void aStopScriptStopsWhenTheReferenceInAValueHasAnEndOfALine(String lineEnd) {
		ObjectNode method = method("0", "tickets.read");
		((ObjectNode) method.at("/request/body/fields")).put("title",
				"#00AA11.(response).body.$['a" + lineEnd + "return 5;//']");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/tickets_read_1/request/body/title")
			.allSatisfy((_, code) -> assertStopsWithAnError(code));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\n", "\r\n", "\u2028" })
	void aStopScriptHoldsEachLineOfAPythonScriptAndStopsWhenItHasMoreThan1(String lineEnd) {
		ObjectNode method = method("0", "tickets.read").put("color", "#9EC798");
		ObjectNode binding = withLanguage(
				fieldBinding("#9EC798", "body.$.limit", "RESULT_VAR = VAR_0;" + lineEnd + "return 5;"), "python3");

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(withSteps(method), binding),
				Optional.of(ENGINE));

		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/tickets_read_1/request/body/limit")
			.allSatisfy((_, code) -> {
				assertThat(code).contains("// RESULT_VAR = VAR_0;", "// return 5;");
				assertStopsWithAnError(code);
			});
	}

	/// The line for the missing header repeats its name. The file holds each character as a JSON escape.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "X\\nreturn 5;//\\u0000", "X\\rreturn 5;//\\u0000", "X\\u2028return 5;//\\u0000",
			"X\\u2029return 5;//\\u0000", "\\nAuthorization", "\\rAuthorization", "\\u2028Authorization",
			"\\u2029Authorization" })
	void aStopScriptNamesTheMissingHeaderAndStopsWhenTheNameOfTheHeaderHasAnEndOfALine(String name) {
		String file = withSteps(withHeader(method("0", "tickets.read"), "{ \"" + MARKER + "\": \"return 5;\" }"))
			.toString()
			.replace(MARKER, name);

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/script_1").allSatisfy((_, code) -> {
			assertThat(code).startsWith("// Missing in tickets_read_1: /request/header/");
			assertStopsWithAnError(code);
		});
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\n", "\r", "\u2028", "\u2029" })
	void aStopScriptNamesTheVariableAndTheNodeAndStopsWhenTheReferenceOfTheVariableHasAnEndOfALine(
			String lineEnd) {
		ObjectNode file = withSteps(method("0", "tickets.read").put("color", "#FFCFB5"),
				withFields(method("1", "objects.make").put("color", "#9EC798"), "{ \"title\": \"a\" }"));
		ObjectNode binding = fieldBindingFrom(List.of("#FFCFB5.(response).body.$['a" + lineEnd + "return 5;//']"),
				"#9EC798", "body.$.title", "RESULT_VAR = VAR_0");

		ConvertedTemplate converted = ConvertedTemplate.of(
				withFieldBindings(file, withVariables(withLanguage(binding, "python3"), null)), Optional.of(ENGINE));

		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/objects_make_1/request/body/title")
			.allSatisfy((_, code) -> {
				assertThat(code).contains("// VAR_0 = #FFCFB5.(response).body.$['a",
						"// #FFCFB5: tickets_read_1\n");
				assertStopsWithAnError(code);
			});
	}

	/// Each old text would end the run of the script without an error when its second line is no comment.
	@ParameterizedTest(name = "{0}")
	@MethodSource("oldTexts")
	void aStopScriptHoldsEachLineOfTheOldExpressionAndStopsWhenItHasAnEndOfALine(String rule, ObjectNode step,
			String field) {
		String code = ConvertedTemplate.of(withSteps(step)).stopScripts().get(field);

		assertThat(code).contains("a = 1", "return 'open';");
		assertStopsWithAnError(code);
	}

	static Stream<Arguments> oldTexts() {
		return Stream.of(anIf("a line feed", "a = 1\nreturn 'open';"),
				anIf("a carriage return", "a = 1\rreturn 'open';"),
				anIf("a carriage return and a line feed", "a = 1\r\nreturn 'open';"),
				anIf("U+2028", "a = 1\u2028return 'open';"), anIf("U+2029", "a = 1\u2029return 'open';"),
				anIf("empty lines", "a = 1\n\n\r\r\nreturn 'open';\n"),
				anIf("the end of a comment", "a = 1 */ return 'open'; /*"),
				arguments("a line feed in a LOOP", loop("0").put("expression", "a = 1\nreturn 'open';"), ITEMS));
	}

	private static Arguments anIf(String rule, String expression) {
		return arguments(rule, condition("0").put("expression", expression), CONDITION);
	}

	/// Each line end is a part of a pattern that RE2 refuses, and the second line would end the run without an error.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\n", "\r", "\r\n", "\u2028", "\u2029" })
	void aStopScriptHoldsEachLineOfTheOldConditionAndStopsWhenASaveRefusesTheConvertedCondition(String lineEnd) {
		ConvertedTemplate converted = ConvertedCondition
			.of("<state> RegExp '(?=o)open" + lineEnd + "return true;//'");

		ConvertedCondition.assertIsTheOnlyStopScript(converted);
		String code = converted.stopScripts().get(CONDITION);
		assertThat(code).contains("RegExp '(?=o)open", "// return true;//'");
		assertStopsWithAnError(code);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "x", "\n", "\uD83D\uDE00" })
	void aStopScriptIsNotLongerThanAScriptAndStopsWhenTheConditionIsLonger(String character) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(condition("0").put("expression", character.repeat(MAX_CHARACTERS + 1))));

		String code = converted.stopScripts().get(CONDITION);
		assertThat(code.codePointCount(0, code.length())).isLessThanOrEqualTo(MAX_CHARACTERS);
		assertStopsWithAnError(code);
	}

	/// The file holds each character as a JSON escape, because a Java text with half of a surrogate pair does not
	/// keep it in UTF-8.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\\u0000", "\\ud800" })
	void aStopScriptStopsWhenTheConditionHasACharacterThatAScriptCannotHave(String escape) {
		String file = withSteps(condition("0").put("expression", MARKER)).toString()
			.replace(MARKER, "open" + escape + "closed");

		OldTemplateResult result = OldTemplateConverter.convert(
				WorkflowBody.parse(file.getBytes(StandardCharsets.UTF_8)).orElseThrow(),
				ConvertedTemplate.EACH_CODE_CORRECT);

		assertThat(result).isInstanceOfSatisfying(OldTemplateResult.Converted.class, converted -> {
			String code = new ConvertedTemplate(converted.body(), converted.warnings()).stopScripts().get(CONDITION);
			assertThat(code).contains("// open?closed");
			assertStopsWithAnError(code);
		});
	}

	@Test
	void aStopScriptStandsInTheItemsWithAWarningAndStopsWhenTheLoopHasNoExpression() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(loop("0").putNull("expression")));

		assertThat(converted.stopScripts()).containsOnlyKeys(ITEMS);
		assertStopsWithAnError(converted.stopScripts().get(ITEMS));
		assertThat(converted.warnings()).extracting(CheckResponse.Entry::alias, CheckResponse.Entry::code)
			.containsExactly(tuple("loop_1", "stop-script"));
		assertThat(converted.causes()).isEqualTo(Map.of(ITEMS, "list"));
	}

	/// An old text can be a credential, and core looks for none in the code of a script. Only the alias of the node and the
	/// name of its header are in the code.
	@Test
	void aStopScriptHoldsNoOtherTextOfTheFileWhenItStandsForAStepAHeaderOrAJump() {
		ObjectNode method = withTheMarker(method("0", "tickets.read")).put("jump", MARKER);
		method.putObject("globalWrites").put("global." + MARKER, MARKER);
		ObjectNode file = withSteps(method, withTheMarker(webhook("1", MARKER))).put("name", MARKER)
			.put("description", MARKER);

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.stopScripts()).hasSizeGreaterThanOrEqualTo(3)
			.allSatisfy((_, code) -> assertThat(code).isNotBlank().doesNotContain(MARKER))
			.containsValue("// Missing in tickets_read_1: /request/header/Authorization\n"
					+ StopScripts.lastLine("credential"));
	}

	private static ObjectNode withTheMarker(ObjectNode method) {
		method.put("label", MARKER);
		ObjectNode request = (ObjectNode) method.get("request");
		request.put("endpoint", "https://api.example.com/" + MARKER);
		((ObjectNode) request.get("header")).put("Authorization", "Basic " + MARKER);
		((ObjectNode) request.at("/body/fields")).put("password", MARKER);
		return method;
	}

	private static void assertStopsWithAnError(String code) {
		assertThat(ENGINE.check(code, List.of(), WaitBudget.withoutALimit())).as("the check of the code")
			.isInstanceOf(ScriptCheck.Correct.class);
		assertThat(run(code)).as("the run of the code")
			.isInstanceOfSatisfying(ScriptOutcome.Failed.class,
					failed -> assertThat(failed.error()).isEqualTo("Error"));
		assertThat(run(WITH_THE_MESSAGE_AS_THE_RESULT.formatted(code))).as("the message of the error")
			.isInstanceOfSatisfying(ScriptOutcome.Returned.class,
					returned -> assertThat(returned.json()).startsWith("\"Not converted: "));
	}

	private static ScriptOutcome run(String code) {
		ScriptPreparation preparation = ENGINE.prepare(code, List.of(), LIMITS, WaitBudget.withoutALimit());
		assertThat(preparation).as("the preparation of the code").isInstanceOf(ScriptPreparation.Prepared.class);
		return ENGINE.run(((ScriptPreparation.Prepared) preparation).script(), ZoneOffset.UTC,
				_ -> Optional.of("{}"), () -> false);
	}

}
