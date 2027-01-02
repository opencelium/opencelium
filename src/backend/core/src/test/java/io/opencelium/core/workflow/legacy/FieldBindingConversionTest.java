package io.opencelium.core.workflow.legacy;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.StopScripts;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.COPY;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.fieldBindingFrom;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loopOver;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.webhook;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFieldBindings;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withLanguage;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withVariables;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withXmlResponse;
import static io.opencelium.core.workflow.legacy.ConvertedTemplate.EACH_CODE_CORRECT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// `#FFCFB5` is the color of `tickets_read_1`, and `#9EC798` that of `objects_make_1`, whose body the field bindings
/// fill.
class FieldBindingConversionTest {

	private static final String OLD_REFERENCE = "#FFCFB5.(response).body.$.id";

	private static final String REFERENCE = "{#tickets_read_1.rs.body.$.id}";

	private static final String TARGET = "#9EC798";

	private static final String OTHER_COLOR = "#E6A8D7";

	private static final String LIST = "#FFCFB5.(response).body.$.result[]";

	private static final String CODE = "RESULT_VAR = VAR_0 + 1;";

	private static final String CONVERTED_CODE = "var RESULT_VAR = null;\nRESULT_VAR = VAR_0 + 1;\nreturn RESULT_VAR;";

	private static final String ALIAS = "objects_make_1";

	private static final String BODY = "/draft/nodes/" + ALIAS + "/request/body";

	private static final String TITLE = BODY + "/title";

	private static final String MARKER = "Marker4711";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@ParameterizedTest(name = "{0}")
	@MethodSource("bindingsThatOnlyCopy")
	void convertGivesTheReferenceWhenTheFieldBindingOnlyCopiesAValue(String rule, ObjectNode binding) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(withATarget("{ \"title\": \"New\", \"limit\": 50 }"), binding));

		assertThat(converted.fieldsOfTheBody(ALIAS))
			.isEqualTo(WorkflowRequests.fieldsOf("{ \"title\": \"{#tickets_read_1.rs.body.$.id}\", \"limit\": 50 }"));
		assertThat(converted.stopScripts()).isEmpty();
		assertThat(converted.warnings()).isEmpty();
	}

	static Stream<Arguments> bindingsThatOnlyCopy() {
		ObjectNode withoutAnEnhancement = aCopyInto("body.$.title");
		withoutAnEnhancement.remove("enhancement");
		ObjectNode withoutAListOfTheVariables = aCopyInto("body.$.title");
		((ObjectNode) withoutAListOfTheVariables.get("enhancement")).remove("expertVar");
		return Stream.of(arguments("the script of a copy", aCopyInto("body.$.title")),
				arguments("null as the script", fieldBindingFrom(List.of(OLD_REFERENCE), TARGET, "body.$.title", null)),
				arguments("null as the enhancement", aCopyInto("body.$.title").putNull("enhancement")),
				arguments("no enhancement", withoutAnEnhancement),
				arguments("null as the list of the variables", withVariables(aCopyInto("body.$.title"), null)),
				arguments("a blank list of the variables", withVariables(aCopyInto("body.$.title"), " \n")),
				arguments("no list of the variables", withoutAListOfTheVariables),
				arguments("a list with only the variable of the result",
						withVariables(aCopyInto("body.$.title"), "//var RESULT_VAR = #9EC798.(request).body.$.title;")),
				arguments("2 lines for 1 variable, of which the old engine reads the last one",
						withVariables(aCopyInto("body.$.title"), "//var VAR_0 = #FFCFB5.(response).body.$.name;\n//var VAR_0 = "
								+ OLD_REFERENCE + ";")),
				arguments("an empty script", aBindingWithTheScript("")),
				arguments("a blank script", aBindingWithTheScript(" \n")),
				arguments("the script of a copy between line feeds",
						aBindingWithTheScript("\nRESULT_VAR = VAR_0;\n")),
				arguments("the script of a copy between carriage returns and line feeds",
						aBindingWithTheScript("\r\nRESULT_VAR = VAR_0;\r\n")));
	}

	private static ObjectNode aBindingWithTheScript(String script) {
		return fieldBindingFrom(List.of(OLD_REFERENCE), TARGET, "body.$.title", script);
	}

	/// A copy has the same meaning in each language.
	@ParameterizedTest(name = "{0}")
	@MethodSource("copiesWithoutTheLanguageJs")
	void convertGivesTheReferenceWhenTheLanguageOfACopyIsNotJs(String language, ObjectNode binding) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(withATarget("{ \"title\": \"New\", \"limit\": 50 }"), binding), EACH_CODE_CORRECT);

		assertThat(converted.fieldsOfTheBody(ALIAS))
			.isEqualTo(WorkflowRequests.fieldsOf("{ \"title\": \"{#tickets_read_1.rs.body.$.id}\", \"limit\": 50 }"));
		assertThat(converted.stopScripts()).isEmpty();
		assertThat(converted.warnings()).isEmpty();
	}

	static Stream<Arguments> copiesWithoutTheLanguageJs() {
		ObjectNode withoutALanguage = aCopyInto("body.$.title");
		((ObjectNode) withoutALanguage.get("enhancement")).remove("language");
		return Stream.of(arguments("python3", withLanguage(aCopyInto("body.$.title"), "python3")),
				arguments("no language", withoutALanguage));
	}

	/// `copy` stands for the reference in the expected body.
	@ParameterizedTest(name = "{0}")
	@MethodSource("targets")
	void convertGivesTheReferenceInPlaceOfOnlyTheTargetWhenTheBodyShowsAnotherValueThere(String target, String field,
			String fields, String body) {
		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(withATarget(fields), aCopyInto(field)));

		assertThat(converted.fieldsOfTheBody(ALIAS))
			.isEqualTo(WorkflowRequests.fieldsOf(body.replace("copy", "{#tickets_read_1.rs.body.$.id}")));
		assertThat(converted.stopScripts()).isEmpty();
		assertThat(converted.warnings()).isEmpty();
	}

	static Stream<Arguments> targets() {
		return Stream.of(
				arguments("null in the body", "body.$.title", "{ \"title\": null, \"limit\": 50 }",
						"{ \"title\": \"copy\", \"limit\": 50 }"),
				arguments("an object in the body", "body.$.title", "{ \"title\": { \"text\": \"a\" }, \"limit\": 50 }",
						"{ \"title\": \"copy\", \"limit\": 50 }"),
				arguments("another reference in the body", "body.$.title",
						"{ \"title\": \"#FFCFB5.(response).body.$.a\" }", "{ \"title\": \"copy\" }"),
				arguments("a reference without a rule in the body", "body.$.title",
						"{ \"title\": \"#00AA11.(response).body.$.a\" }", "{ \"title\": \"copy\" }"),
				arguments("a paging value in the body", "body.$.page", "{ \"page\": \"@{page}\", \"limit\": 50 }",
						"{ \"page\": \"copy\", \"limit\": 50 }"),
				arguments("the key of a script in the body", "body.$.title",
						"{ \"title\": { \"$oc_script\": { \"code\": \"a\" } } }", "{ \"title\": \"copy\" }"),
				arguments("a field of an object", "body.$.params.title",
						"{ \"title\": \"a\", \"params\": { \"title\": \"b\", \"sort\": \"id\" } }",
						"{ \"title\": \"a\", \"params\": { \"title\": \"copy\", \"sort\": \"id\" } }"),
				arguments("a name in quotes", "body.$.['@scope.name']", "{ \"@scope.name\": \"a\", \"limit\": 50 }",
						"{ \"@scope.name\": \"copy\", \"limit\": 50 }"),
				arguments("a name with a colon", "body.$.ns:Name", "{ \"Name\": \"a\", \"ns:Name\": \"b\" }",
						"{ \"Name\": \"a\", \"ns:Name\": \"copy\" }"),
				arguments("an element of a list", "body.$.ids[1]", "{ \"ids\": [ 5, 6, 7 ] }",
						"{ \"ids\": [ 5, \"copy\", 7 ] }"),
				arguments("a field of an element of a list", "body.$.items[0].id",
						"{ \"items\": [ { \"id\": 5, \"count\": 1 }, { \"id\": 6 } ] }",
						"{ \"items\": [ { \"id\": \"copy\", \"count\": 1 }, { \"id\": 6 } ] }"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "body.$.ids[]", "body.$.ids[*]" })
	void convertGivesTheReferenceToTheListWhenTheFieldBindingCopiesAListIntoAListThatTheBodyShowsAsAText(
			String field) {
		ObjectNode binding = fieldBindingFrom(List.of("#FFCFB5.(response).body.$.result[].id"), TARGET, field, COPY);

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(
				withATarget("{ \"ids\": \"#FFCFB5.(response).body.$.result[].id\", \"limit\": 50 }"), binding));

		assertThat(converted.fieldsOfTheBody(ALIAS)).isEqualTo(WorkflowRequests
			.fieldsOf("{ \"ids\": \"{#tickets_read_1.rs.body.$.result[*].id}\", \"limit\": 50 }"));
		assertThat(converted.stopScripts()).isEmpty();
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			a field of the request   | #FFCFB5.(request).body.$.title         | {#tickets_read_1.rq.body.$.title}
			a header of the response | #FFCFB5.(response).header.$.Location   | {#tickets_read_1.rs.header.$.Location}
			the status code          | #FFCFB5.(response).status              | {#tickets_read_1.rs.status}
			success                  | #FFCFB5.(response).success.result[].id | {#tickets_read_1.rs.body.$.result[*].id}
			a name in quotes         | #FFCFB5.(response).body.$.$poolId      | {#tickets_read_1.rs.body.$['$poolId']}
			""")
	void convertFollowsTheRulesOfTheReferencesWhenTheFieldBindingCopiesAnotherPartOfAnEarlierStep(String part,
			String old, String reference) {
		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(withATarget("{ \"title\": \"New\" }"),
				fieldBindingFrom(List.of(old), TARGET, "body.$.title", COPY)));

		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("title", reference);
		assertThat(converted.stopScripts()).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("readersInABlock")
	void convertReadsTheReferenceFromThePlaceOfTheFilledStepWhenIfsAndLoopsAreAroundTheSteps(String rule,
			ObjectNode file, String old, String reference) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(file, fieldBindingFrom(List.of(old), TARGET, "body.$.title", COPY)));

		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("title", reference);
	}

	static Stream<Arguments> readersInABlock() {
		String ofTheOtherMethod = "#E6A8D7.(response).body.$.id";
		return Stream.of(
				arguments("the letter of the LOOP around the filled step",
						withSteps(tickets(), loopOver("1", "i", LIST), target("1_0")),
						"#FFCFB5.(response).body.$.result[i].id",
						"{#tickets_read_1.rs.body.$.result[{#loop_1.index}].id}"),
				arguments("a method in a finished LOOP",
						withSteps(tickets(), loopOver("1", "i", LIST), otherMethod("1_0"), loopOver("2", "i", LIST),
								target("2_0")),
						ofTheOtherMethod, "{#tickets_close_1[{#loop_2.index}].rs.body.$.id?}"),
				arguments("a method in an IF that is not around the filled step",
						withSteps(tickets(), condition("1"), otherMethod("1_0"), target("2")), ofTheOtherMethod,
						"{#tickets_close_1.rs.body.$.id?}"));
	}

	@Test
	void convertGivesEachTargetItsOwnReferenceWhen1FieldBindingFillsStepsIn2Loops() {
		ObjectNode binding = fieldBindingFrom(List.of("#FFCFB5.(response).body.$.result[i].id"), TARGET, "body.$.title",
				COPY);
		((ArrayNode) binding.get("to")).addObject()
			.put("color", OTHER_COLOR)
			.put("type", "request")
			.put("field", "body.$.limit");

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(withSteps(tickets(),
				loopOver("1", "i", LIST), target("1_0"), loopOver("2", "i", LIST), otherMethod("2_0")), binding));

		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("title",
				"{#tickets_read_1.rs.body.$.result[{#loop_1.index}].id}");
		assertThat(converted.fieldsOfTheBody("tickets_close_1")).containsEntry("limit",
				"{#tickets_read_1.rs.body.$.result[{#loop_2.index}].id}");
		assertThat(converted.stopScripts()).isEmpty();
	}

	@Test
	void convertGivesTheFirstReferenceWhenTheScriptOnlyCopiesIt() {
		ObjectNode binding = fieldBindingFrom(List.of(OLD_REFERENCE, "#FFCFB5.(response).body.$.name"), TARGET,
				"body.$.title", COPY);

		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(withATarget("{ \"title\": \"New\" }"), binding));

		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("title", REFERENCE);
		assertThat(converted.stopScripts()).isEmpty();
	}

	/// Some old files have the letter of the LOOP only in the list of the variables, which the old engine reads.
	@Test
	void convertGivesTheReferenceOfTheListOfTheVariablesWhenTheFieldBindingNamesAnotherPath() {
		ObjectNode withAListAsTheResponse = tickets();
		((ObjectNode) withAListAsTheResponse.at("/response/success/body")).put("type", "array");
		ObjectNode binding = withVariables(
				fieldBindingFrom(List.of("#FFCFB5.(response).body.$.number"), TARGET, "body.$.title", COPY), """
						//var RESULT_VAR = #9EC798.(request).body.$.title;
						//var VAR_0 = #FFCFB5.(response).body.$.[i].number;""");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(withSteps(withAListAsTheResponse,
					loopOver("1", "i", "#FFCFB5.(response).body.$.[]"), target("1_0")), binding));

		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("title",
				"{#tickets_read_1.rs.body.$[{#loop_1.index}].number}");
		assertThat(converted.stopScripts()).isEmpty();
	}

	/// A global variable has no color, so only the list of the variables can name it.
	@Test
	void convertGivesTheReferenceToTheGlobalVariableWhenTheListOfTheVariablesNamesOne() {
		ObjectNode binding = withVariables(aCopyInto("body.$.title"), """
				//var RESULT_VAR = #9EC798.(request).body.$.title;
				//var VAR_0 = {{global.limit.max}};
				//var VAR_1 = #FFCFB5.(response).body.$.id;""");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(withATarget("{ \"title\": \"New\" }"), binding));

		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("title", "{#global.limit.$.max}");
		assertThat(converted.stopScripts()).isEmpty();
	}

	@Test
	void convertGivesTheExpressionOfTheWebhookValueWhenTheListOfTheVariablesNamesOne() {
		ObjectNode binding = withVariables(aCopyInto("body.$.title"), "//var VAR_0 = ${ticketId:string};");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(withATarget("{ \"title\": \"New\" }"), binding));

		assertThat(converted.fieldsOfTheBody(ALIAS)).isEqualTo(WorkflowRequests.fieldsOf("""
				{ "title": { "$oc_expr": "text({#webhook.body.$.ticketId} orElse {#webhook.query.$.ticketId})" } }"""));
		assertThat(converted.stopScripts()).isEmpty();
	}

	/// Each of the 2 could be the correct one, and the other one would be lost without a warning.
	@ParameterizedTest(name = "{0}, then a copy")
	@ValueSource(strings = { "RESULT_VAR = VAR_0 + 1;", COPY })
	void convertGivesAStopScriptWhenACopyFillsTheFieldOfAnEarlierFieldBinding(String scriptOfTheEarlierOne) {
		ObjectNode earlier = fieldBindingFrom(List.of("#FFCFB5.(response).body.$.name"), TARGET, "body.$.title",
				scriptOfTheEarlierOne);

		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(withATarget("{ \"title\": \"New\", \"id\": 5 }"), earlier,
					aCopyInto("body.$.title"), aCopyInto("body.$.id")));

		assertStopScriptOnlyInTheTitle(converted);
		assertThat(converted.causes()).isEqualTo(Map.of(TITLE, "other"));
	}

	@ParameterizedTest(name = "{0}")
	@NullSource
	@ValueSource(strings = " \n")
	void convertGivesAStopScriptWithTheOldReferencesWhenAFieldBindingWithoutAScriptHas2References(
			@Nullable String script) {
		ObjectNode binding = fieldBindingFrom(List.of(OLD_REFERENCE, "#FFCFB5.(response).body.$.name"), TARGET,
				"body.$.title", script);

		ConvertedTemplate converted = convertWithACopyIntoTheId(binding);

		assertStopScriptOnlyInTheTitle(converted);
		assertThat(converted.stopScripts().get(TITLE)).as("the code").isEqualTo("""
				// #FFCFB5.(response).body.$.id
				// #FFCFB5.(response).body.$.name
				// #FFCFB5: tickets_read_1
				throw new Error('Not converted: unknown-source. Replace this script.');""");
	}

	@Test
	void convertNamesTheNodeBelowTheOldReferenceWhenACopiedReferenceHasNoRule() {
		String ofXml = "#E6A8D7.(response).body.$.name";
		ObjectNode file = withSteps(tickets(), withXmlResponse(otherMethod("1")), target("2"));

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(file,
				fieldBindingFrom(List.of(ofXml), TARGET, "body.$.title", COPY), aCopyInto("body.$.id")));

		assertStopScriptOnlyInTheTitle(converted);
		assertThat(StopScripts.commentOf(converted.stopScripts().get(TITLE))).startsWith("// " + ofXml)
			.contains("// #E6A8D7: tickets_close_1");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWithoutARule")
	void convertNamesTheReferenceOfEachVariableAndTheNodeOfEachColorWhenTheOldCodeHasNoRule(String rule,
			String language, String code) {
		List<String> oldCode = code.lines().map(line -> "// " + line).toList();

		List<String> comment = commentOfTheCode(
				withLanguage(codeWith(code, OLD_REFERENCE, "#E6A8D7.(response).body.$.name"), language));

		assertThat(comment).startsWith(oldCode.toArray(String[]::new));
		assertThat(comment.subList(oldCode.size(), comment.size())).containsExactlyInAnyOrder(
				"// VAR_0 = #FFCFB5.(response).body.$.id", "// VAR_1 = #E6A8D7.(response).body.$.name",
				"// #FFCFB5: tickets_read_1", "// #E6A8D7: tickets_close_1");
	}

	static Stream<Arguments> codesWithoutARule() {
		return Stream.of(arguments("another language", "python3", "text = VAR_0\nRESULT_VAR = text + VAR_1"),
				arguments("a change of a global variable", "js", "set(\"limit\", VAR_0);\nRESULT_VAR = VAR_1;"),
				arguments("a call of a variable", "js", "RESULT_VAR = VAR_1(VAR_0);"),
				arguments("another form of ref", "js", "RESULT_VAR = ref(VAR_1) + VAR_0;"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("listsOfTheVariables")
	void convertGivesTheReferencesThatTheOldEngineReadsWhenTheListOfTheVariablesHasOrHasNoLineForThem(String rule,
			@Nullable String variables, List<String> lines) {
		ObjectNode binding = codeWith("RESULT_VAR = VAR_0", OLD_REFERENCE, "#FFCFB5.(response).body.$.name");

		List<String> comment = commentOfTheCode(withVariables(withLanguage(binding, "python3"), variables));

		assertThat(comment).filteredOn(line -> line.startsWith("// VAR_")).containsExactlyInAnyOrderElementsOf(lines);
	}

	static Stream<Arguments> listsOfTheVariables() {
		String result = "//var RESULT_VAR = #9EC798.(request).body.$.title;";
		List<String> ofTheListFrom = List.of("// VAR_0 = #FFCFB5.(response).body.$.id",
				"// VAR_1 = #FFCFB5.(response).body.$.name");
		return Stream.of(arguments("null", null, ofTheListFrom), arguments("a blank list", " \n", ofTheListFrom),
				arguments("only the line of the result", result, ofTheListFrom),
				arguments("another reference than the list from", result + "\n//var VAR_0 = #FFCFB5.(response).status;",
						List.of("// VAR_0 = #FFCFB5.(response).status")),
				arguments("2 lines for 1 variable, of which the old engine reads the last one",
						"//var VAR_0 = #FFCFB5.(response).body.$.id;\n//var VAR_0 = #FFCFB5.(response).body.$.team;",
						List.of("// VAR_0 = #FFCFB5.(response).body.$.team")),
				arguments("2 variables with the same reference",
						"//var VAR_0 = #FFCFB5.(response).body.$.id;\n//var VAR_1 = #FFCFB5.(response).body.$.id;",
						List.of("// VAR_0 = #FFCFB5.(response).body.$.id", "// VAR_1 = #FFCFB5.(response).body.$.id")),
				arguments("a global variable and a webhook value",
						"//var VAR_0 = {{global.limit.max}};\n//var VAR_1 = ${ticketId:string};",
						List.of("// VAR_0 = {{global.limit.max}}", "// VAR_1 = ${ticketId:string}")));
	}

	/// A save accepts 50 inputs, but the comment has a line for each variable.
	@Test
	void convertNamesTheReferenceOfEachVariableAndTheNodeOnly1TimeWhenTheCodeHasMoreThan50Variables() {
		List<String> references = IntStream.range(0, 60).mapToObj(i -> "#FFCFB5.(response).body.$.f" + i).toList();

		List<String> comment = commentOfTheCode(codeWith(CODE, references.toArray(String[]::new)));

		assertThat(comment).startsWith("// " + CODE)
			.containsExactlyInAnyOrderElementsOf(Stream
				.concat(Stream.of("// " + CODE, "// #FFCFB5: tickets_read_1"),
						IntStream.range(0, 60).mapToObj(i -> "// VAR_" + i + " = " + references.get(i)))
				.toList());
	}

	/// The step stands after the field that gets the code.
	@Test
	void convertNamesTheNodeOfTheReferenceInACallOfRefWhenTheOldCodeGetsAStopScript() {
		ObjectNode file = withSteps(tickets(), target("1"), otherMethod("2"));

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(file,
				codeWith("RESULT_VAR = VAR_0 + ref(\"#E6A8D7.(response).body.$.name\");", OLD_REFERENCE)),
				EACH_CODE_CORRECT);

		assertThat(StopScripts.commentOf(converted.stopScripts().get(TITLE))).contains(
				"// VAR_0 = #FFCFB5.(response).body.$.id", "// #FFCFB5: tickets_read_1", "// #E6A8D7: tickets_close_1");
	}

	/// The second line is in another form, so the code has no rule.
	@Test
	void convertNamesTheReferenceOfTheVariableWhenAnotherLineOfTheListHasAnotherForm() {
		List<String> comment = commentOfTheCode(withVariables(codeWith(CODE, OLD_REFERENCE),
				"//var VAR_0 = #FFCFB5.(response).body.$.team;\n//var total = #FFCFB5.(response).body.$.name;"));

		assertThat(comment).contains("// VAR_0 = #FFCFB5.(response).body.$.team", "// #FFCFB5: tickets_read_1");
	}

	/// Such a text can be a credential.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { MARKER, MARKER + " {%#FFCFB5.(response).body.$.id%}",
			"{%#FFCFB5.(response).body.$.id%}" + MARKER })
	void convertShowsNoTextOfAVariableThatIsNoReferenceWhenTheOldCodeGetsAStopScript(String text) {
		ObjectNode binding = withVariables(codeWith(CODE, OLD_REFERENCE),
				"//var VAR_0 = " + text + ";\n//var VAR_1 = #FFCFB5.(response).body.$.name;");

		List<String> comment = commentOfTheCode(binding);

		assertThat(comment).contains("// VAR_1 = #FFCFB5.(response).body.$.name")
			.noneMatch(line -> line.contains(MARKER));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "RESULT_VAR = VAR_1;", "RESULT_VAR = VAR_0.id;", "RESULT_VAR = VAR_0 + VAR_1;",
			"RESULT_VAR = VAR_0;\nRESULT_VAR = 5;", "// RESULT_VAR = VAR_0;", "if (VAR_1) RESULT_VAR = VAR_0;" })
	void convertGivesAScriptWithTheOldCodeAndEachReferenceWhenTheScriptDoesMoreThanACopy(String script) {
		ObjectNode binding = fieldBindingFrom(List.of(OLD_REFERENCE, "#FFCFB5.(response).body.$.name"), TARGET,
				"body.$.title", script);

		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(withATarget("{ \"title\": \"New\", \"id\": 5 }"), binding, aCopyInto("body.$.id")),
					EACH_CODE_CORRECT);

		assertThat(converted.scripts()).isEqualTo(Map.of(TITLE,
				Map.of("inputs", Map.of("VAR_0", REFERENCE, "VAR_1", "{#tickets_read_1.rs.body.$.name}"), "code",
						"var RESULT_VAR = null;\n<old>\nreturn RESULT_VAR;".replace("<old>", script))));
		assertThat(converted.warnings()).isEmpty();
		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("id", REFERENCE);
	}

	@Test
	void convertGivesTheScriptOfEachTargetItsOwnReferenceWhen1FieldBindingWithCodeFillsStepsIn2Loops() {
		ObjectNode binding = fieldBindingFrom(List.of("#FFCFB5.(response).body.$.result[i].id"), TARGET, "body.$.title",
				CODE);
		((ArrayNode) binding.get("to")).addObject()
			.put("color", OTHER_COLOR)
			.put("type", "request")
			.put("field", "body.$.limit");

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(withSteps(tickets(),
				loopOver("1", "i", LIST), target("1_0"), loopOver("2", "i", LIST), otherMethod("2_0")), binding),
				EACH_CODE_CORRECT);

		assertThat(converted.scripts()).isEqualTo(Map.of(TITLE,
				Map.of("inputs", Map.of("VAR_0", "{#tickets_read_1.rs.body.$.result[{#loop_1.index}].id}"), "code",
						CONVERTED_CODE),
				"/draft/nodes/tickets_close_1/request/body/limit",
				Map.of("inputs", Map.of("VAR_0", "{#tickets_read_1.rs.body.$.result[{#loop_2.index}].id}"), "code",
						CONVERTED_CODE)));
		assertThat(converted.warnings()).isEmpty();
	}

	/// An input accepts no script, so the stop script stands in place of the field.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			an unknown color        | #00AA11.(response).body.$.id
			a later method          | #B3E5FC.(response).body.$.id
			a letter without a LOOP | #FFCFB5.(response).body.$.result[i].id
			""")
	void convertGivesAStopScriptWithTheOldCodeWhenAReferenceOfTheCodeHasNoRule(String rule, String old) {
		ObjectNode file = withSteps(tickets(), target("1"),
				method("2", "tickets.find").put("color", "#B3E5FC"));

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(file,
				fieldBindingFrom(List.of(old), TARGET, "body.$.title", CODE), aCopyInto("body.$.id")),
				EACH_CODE_CORRECT);

		assertStopScriptOnlyInTheTitle(converted);
		assertThat(converted.stopScripts().get(TITLE)).as("the code").contains("// RESULT_VAR = VAR_0 + 1;\n");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "5", "{}",
			"\"//var RESULT_VAR = #9EC798.(request).body.$.title;\\n//var VAR_1 = #FFCFB5.(response).body.$.id;\"",
			"\"//var VAR_0 = FFCFB5.(response).body.$.id;\"",
			"\"// var VAR_0 = #FFCFB5.(response).body.$.name;\"",
			"\"//var RESULT_VAR = #9EC798.(request).body.$.title; //var VAR_0 = #FFCFB5.(response).body.$.name;\"" })
	void convertGivesAStopScriptWhenTheListOfTheVariablesGivesNoReferenceForTheCopy(String variables) {
		ObjectNode binding = aCopyInto("body.$.title");
		((ObjectNode) binding.get("enhancement")).set("expertVar", JSON.readTree(variables));

		assertStopScriptOnlyInTheTitle(convertWithACopyIntoTheId(binding));
	}

	/// A text that only looks like a reference would go to the external system as it is.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "[]", "[ 5 ]", "[ {} ]",
			"[ { \"color\": null, \"type\": \"response\", \"field\": \"body.$.id\" } ]",
			"[ { \"color\": \"FFCFB5\", \"type\": \"response\", \"field\": \"body.$.id\" } ]",
			"[ { \"color\": \"#FFCFB5\", \"type\": \"query\", \"field\": \"body.$.id\" } ]",
			"[ { \"color\": \"#FFCFB5\", \"type\": \"response\", \"field\": null } ]" })
	void convertGivesAStopScriptWithoutAnOldTextWhenTheReferenceOfTheFieldBindingHasAnIncorrectForm(String from) {
		ObjectNode binding = fieldBindingFrom(List.of(OLD_REFERENCE), TARGET, "body.$.title", null);
		binding.set("from", JSON.readTree(from));

		ConvertedTemplate converted = convertWithACopyIntoTheId(binding);

		assertStopScriptOnlyInTheTitle(converted);
		assertThat(converted.stopScripts().get(TITLE)).as("the code").doesNotContain("//");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"RESULT_VAR = VAR_0;\"", "[]", "{ \"expertCode\": 5 }", "{ \"expertCode\": {} }" })
	void convertGivesAStopScriptWhenTheScriptOfTheFieldBindingHasAnIncorrectForm(String enhancement) {
		ObjectNode binding = fieldBindingFrom(List.of(OLD_REFERENCE), TARGET, "body.$.title", null);
		binding.set("enhancement", JSON.readTree(enhancement));

		assertStopScriptOnlyInTheTitle(convertWithACopyIntoTheId(binding));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			an unknown color                | #00AA11.(response).body.$.id
			a webhook step                  | #7A7A7A.(response).body.$.id
			a later method                  | #B3E5FC.(response).body.$.id
			the method with the filled body | #9EC798.(response).body.$.id
			a path into an XML response     | #E6A8D7.(response).body.$.id
			the response of an error        | #FFCFB5.(response).fail.message
			a letter without a LOOP         | #FFCFB5.(response).body.$.result[i].id
			""")
	void convertGivesAStopScriptWithTheOldReferenceWhenTheCopiedReferenceHasNoRule(String rule, String old) {
		ObjectNode file = withSteps(tickets(), webhook("1", "start.billing").put("color", "#7A7A7A"),
				withXmlResponse(otherMethod("2")), target("3"), method("4", "tickets.find").put("color", "#B3E5FC"));

		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(file, fieldBindingFrom(List.of(old), TARGET, "body.$.title", COPY),
					aCopyInto("body.$.id")));

		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/script_1", TITLE);
		assertThat(converted.stopScripts().get(TITLE)).contains("// " + old + "\n");
		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("id", REFERENCE);
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			xml-response   | #E6A8D7.(response).body.$.id
			unknown-source | #00AA11.(response).body.$.id
			unknown-round  | #FFCFB5.(response).body.$.result[i].id
			""")
	void convertGivesTheCauseOfTheReferenceWhenAFieldBindingCopiesItOrHasItAsAVariable(String cause, String old) {
		ObjectNode file = withSteps(tickets(), withXmlResponse(otherMethod("1")), target("2"));

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(file,
				fieldBindingFrom(List.of(old), TARGET, "body.$.title", COPY),
				fieldBindingFrom(List.of(OLD_REFERENCE, old), TARGET, "body.$.id", "RESULT_VAR = VAR_0 + VAR_1;")),
				EACH_CODE_CORRECT);

		assertThat(converted.causes()).isEqualTo(Map.of(TITLE, cause, BODY + "/id", cause));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"color\": \"FFCFB5\", \"type\": \"response\", \"field\": \"body.$.id\" }",
			"{ \"color\": null, \"type\": \"response\", \"field\": \"body.$.id\" }",
			"{ \"color\": \"#FFCFB5\", \"type\": \"query\", \"field\": \"body.$.id\" }",
			"{ \"color\": \"#FFCFB5\", \"type\": \"response\", \"field\": null }" })
	void convertGivesTheCauseUnknownSourceWhenTheReferenceOfTheFieldBindingIsIncorrect(String from) {
		ObjectNode binding = fieldBindingFrom(List.of(OLD_REFERENCE), TARGET, "body.$.title", null);
		binding.set("from", JSON.readTree("[ " + from + " ]"));

		assertThat(convertWithACopyIntoTheId(binding).causes()).isEqualTo(Map.of(TITLE, "unknown-source"));
	}

	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			unknown-source | //var VAR_0 = FFCFB5.(response).body.$.id;
			code           | // var VAR_0 = #FFCFB5.(response).body.$.name;
			code           | //var total = #FFCFB5.(response).body.$.name;
			""")
	void convertGivesTheCauseOfTheLineWhenTheListOfTheVariablesGivesNoReferenceForTheCopy(String cause,
			String variables) {
		assertThat(convertWithACopyIntoTheId(withVariables(aCopyInto("body.$.title"), variables)).causes())
			.isEqualTo(Map.of(TITLE, cause));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { COPY, CODE })
	void convertGivesTheCauseOnlyToTheTargetOutsideTheLoopWhen1FieldBindingFillsStepsInAndAfterTheLoop(
			String script) {
		ObjectNode binding = fieldBindingFrom(List.of("#FFCFB5.(response).body.$.result[i].id"), TARGET, "body.$.title",
				script);
		((ArrayNode) binding.get("to")).addObject()
			.put("color", OTHER_COLOR)
			.put("type", "request")
			.put("field", "body.$.limit");

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(
				withSteps(tickets(), loopOver("1", "i", LIST), target("1_0"), otherMethod("2")), binding),
				EACH_CODE_CORRECT);

		assertThat(converted.causes())
			.isEqualTo(Map.of("/draft/nodes/tickets_close_1/request/body/limit", "unknown-round"));
	}

	/// 1 value in place of the list would remove its other values, and without the list the copied value is lost.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			each element with []                 | body.$.list[]    | { "list": [ 5, 6 ], "id": 5 }
			each element with [*]                | body.$.list[*]   | { "list": [ 5, 6 ], "id": 5 }
			a field of each element              | body.$.list[].id | { "list": [ { "id": 5, "count": 1 } ], "id": 5 }
			an element beside a paging value     | body.$.list[0]   | { "list": [ 5, "@{page}" ], "id": 5 }
			""")
	void convertGivesAStopScriptInPlaceOfTheFullListWhenTheReferenceCannotStandInIt(String target, String field,
			String fields) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(withATarget(fields), aCopyInto(field), aCopyInto("body.$.id")));

		assertThat(converted.stopScripts()).containsOnlyKeys(BODY + "/list");
		assertThat(converted.causes()).isEqualTo(Map.of(BODY + "/list", "other"));
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, BODY + "/list", "stop-script"));
		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("id", REFERENCE);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			each element with []    | body.$.list[]    | { "list": [ 5, 6 ], "id": 5 }
			each element with [*]   | body.$.list[*]   | { "list": [ 5, 6 ], "id": 5 }
			a field of each element | body.$.list[].id | { "list": [ { "id": 5, "count": 1 } ], "id": 5 }
			""")
	void convertGivesAStopScriptWithTheOldCodeInPlaceOfTheFullListWhenTheCodeFillsSomeOfItsElements(String target,
			String field, String fields) {
		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(withATarget(fields),
				fieldBindingFrom(List.of(OLD_REFERENCE), TARGET, field, CODE), aCopyInto("body.$.id")),
				EACH_CODE_CORRECT);

		assertThat(converted.stopScripts()).containsOnlyKeys(BODY + "/list");
		assertThat(converted.stopScripts().get(BODY + "/list")).contains("// RESULT_VAR = VAR_0 + 1;\n");
		assertThat(converted.causes()).isEqualTo(Map.of(BODY + "/list", "other"));
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, BODY + "/list", "stop-script"));
		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("id", REFERENCE);
	}

	/// The comment of the stop script in the title. `#E6A8D7` is the color of `tickets_close_1`.
	private static List<String> commentOfTheCode(ObjectNode binding) {
		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(
				withSteps(tickets(), otherMethod("1"), target("2")), binding, aCopyInto("body.$.id")),
				EACH_CODE_CORRECT);
		assertStopScriptOnlyInTheTitle(converted);
		return StopScripts.commentOf(converted.stopScripts().get(TITLE));
	}

	private static ObjectNode codeWith(String code, String... references) {
		return fieldBindingFrom(List.of(references), TARGET, "body.$.title", code);
	}

	/// The copy into `id` shows that the stop script is only for the other field binding.
	private static ConvertedTemplate convertWithACopyIntoTheId(ObjectNode bindingOfTheTitle) {
		return ConvertedTemplate.of(withFieldBindings(withATarget("{ \"title\": \"New\", \"id\": 5 }"),
				bindingOfTheTitle, aCopyInto("body.$.id")));
	}

	private static void assertStopScriptOnlyInTheTitle(ConvertedTemplate converted) {
		assertThat(converted.stopScripts()).containsOnlyKeys(TITLE);
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, TITLE, "stop-script"));
		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("id", REFERENCE);
	}

	private static ObjectNode aCopyInto(String field) {
		return fieldBindingFrom(List.of(OLD_REFERENCE), TARGET, field, COPY);
	}

	private static ObjectNode withATarget(String fields) {
		return withSteps(tickets(), withFields(target("1"), fields));
	}

	private static ObjectNode target(String index) {
		return withFields(method(index, "objects.make").put("color", TARGET), "{ \"title\": \"New\", \"id\": 5 }");
	}

	private static ObjectNode tickets() {
		return method("0", "tickets.read").put("color", "#FFCFB5");
	}

	private static ObjectNode otherMethod(String index) {
		return method(index, "tickets.close").put("color", OTHER_COLOR);
	}

}
