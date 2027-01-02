package io.opencelium.core.workflow.legacy;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.StopScripts;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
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
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withXmlBody;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withXmlResponse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// The cause of each open place, and the choice when a place has more than 1. `#FFCFB5` is the color of
/// `tickets_read_1`, and `#E6A8D7` that of `users_read_1`, which answers XML. No method has the color `#00AA11`, and no
/// LOOP has the letter `x`.
class StopScriptCauseTest {

	private static final String TARGET = "#9EC798";

	private static final String BODY = "/draft/nodes/objects_make_1/request/body";

	private static final String CORRECT = "#FFCFB5.(response).body.$.id";

	private static final String OF_XML = "#E6A8D7.(response).body.$.id";

	private static final String OF_AN_UNKNOWN_COLOR = "#00AA11.(response).body.$.id";

	private static final String OF_AN_UNKNOWN_LETTER = "#FFCFB5.(response).body.$.result[x].id";

	@Test
	void convertGivesEachOpenPlaceItsCauseWhenTheFileHasAPartForEachCause() {
		Map<String, String> causes = Map.ofEntries(Map.entry("/draft/nodes/script_5", "credential"),
				Map.entry(BODY + "/number", "refused"), Map.entry(BODY + "/xml", "xml-response"),
				Map.entry("/draft/nodes/users_read_1/request/body", "xml-request"),
				Map.entry("/draft/nodes/script_2", "global-variable-write"),
				Map.entry(BODY + "/python", "other-language"), Map.entry(BODY + "/color", "unknown-source"),
				Map.entry(BODY + "/round", "unknown-round"), Map.entry("/draft/nodes/if_1/condition", "two-lists"),
				Map.entry("/draft/nodes/if_2/condition", "dates"), Map.entry("/draft/nodes/if_3/condition", "condition"),
				Map.entry("/draft/nodes/loop_1/items", "list"), Map.entry(BODY + "/code", "code"),
				Map.entry("/draft/nodes/script_1", "jump"), Map.entry("/draft/nodes/script_3", "webhook-step"),
				Map.entry("/draft/nodes/script_4", "unknown-step"), Map.entry(BODY + "/error", "other"));
		assertThat(causes.values()).as("the causes of this test")
			.containsExactlyInAnyOrderElementsOf(StopScripts.CAUSES.stream().map(StopScripts.Cause::name).toList());

		ConvertedTemplate converted = ConvertedTemplate.of(withAPartForEachCause());

		assertThat(converted.causes()).isEqualTo(causes);
	}

	/// The database keeps 34 digits of a number, so a save refuses a longer one.
	private static ObjectNode withAPartForEachCause() {
		ObjectNode tickets = tickets().put("jump", "1");
		tickets.putObject("globalWrites").put("global.lastTicket", CORRECT);
		ObjectNode objects = withHeader(withFields(target("5"), """
				{ "number": 12345678901234567890123456789012345, "xml": "%s", "color": "%s", "round": "%s",
				  "error": "#FFCFB5.(response).fail.message", "python": "a", "code": "b" }
				""".formatted(OF_XML, OF_AN_UNKNOWN_COLOR, OF_AN_UNKNOWN_LETTER)), """
				{ "Authorization": "Basic abc" }""");
		ObjectNode file = withSteps(tickets, webhook("1", "start.billing"),
				method("2", "files.copy").put("methodType", "FTP"), withXmlBody(users("3")), objects,
				condition("6", ConvertedCondition.oldText("<tags[*]> Contains <vips[*]>")),
				condition("7", ConvertedCondition.oldText("<due> > current_date()")),
				condition("8", ConvertedCondition.oldText("<state> IsTypeOf 'OBJ'")), loop("9").put("expression", "for 5"));
		return withFieldBindings(file, withLanguage(codeInto("python", "RESULT_VAR = VAR_0", CORRECT), "python3"),
				codeInto("code", "RESULT_VAR = VAR_1(VAR_0);", CORRECT, "#FFCFB5.(response).body.$.name"));
	}

	@ParameterizedTest(name = "{1} and {2}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			xml-response   | {%#E6A8D7.(response).body.$.id%}           | {%#00AA11.(response).body.$.id%}
			xml-response   | {%#E6A8D7.(response).body.$.id%}           | {%#FFCFB5.(response).body.$.result[x].id%}
			xml-response   | {%#E6A8D7.(response).body.$.id%}           | {%#FFCFB5.(response).fail.message%}
			unknown-source | {%#00AA11.(response).body.$.id%}           | {%#FFCFB5.(response).body.$.result[x].id%}
			unknown-source | {%#00AA11.(response).body.$.id%}           | {%#FFCFB5.(response).fail.message%}
			unknown-round  | {%#FFCFB5.(response).body.$.result[x].id%} | {%#FFCFB5.(response).fail.message%}
			""")
	void convertGivesTheFirstCauseOfTheTableInThe2SequencesWhenAValueHas2References(String cause, String first,
			String second) {
		ObjectNode objects = withFields(target("2"), "{ \"one\": \"" + first + " " + second + "\", \"two\": \"" + second
				+ " " + first + "\" }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), users("1"), objects));

		assertThat(converted.causes()).isEqualTo(Map.of(BODY + "/one", cause, BODY + "/two", cause));
	}

	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			xml-response   | #E6A8D7.(response).body.$.result[x].id
			xml-response   | #E6A8D7.(response).body.$.result..id
			unknown-source | #00AA11.(response).body.$.result[x].id
			unknown-source | #FFCFB5.(response).body.$.result[x]..id
			unknown-source | #FFCFB5.(response).body.$.result['x']..id
			unknown-source | #FFCFB5.(response).fail.result..id
			unknown-source | {{global.limits[x]..id}}
			unknown-source | ${result[x]..id}
			""")
	void convertGivesTheFirstCauseOfTheTableWhen1ReferenceHas2Causes(String cause, String old) {
		ObjectNode objects = withFields(target("2"), "{ \"title\": \"" + old + "\" }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), users("1"), objects));

		assertThat(converted.causes()).isEqualTo(Map.of(BODY + "/title", cause));
	}

	@Test
	void convertGivesTheCauseUnknownSourceWhenAnIncorrectReferenceReadsAStepInALoopBeforeTheReader() {
		ObjectNode file = withSteps(tickets(), loop("1").put("expression", "for #FFCFB5.(response).body.$.result[*]"),
				method("1_0", "details.read").put("color", "#C77E7E"),
				withFields(target("2"), "{ \"title\": \"#C77E7E.(response).body.$.result..id\" }"));

		assertThat(ConvertedTemplate.of(file).causes()).isEqualTo(Map.of(BODY + "/title", "unknown-source"));
	}

	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			unknown-source | {%#FFCFB5.(response).body.$.result[*].["Host address"]%}
			unknown-source | {%#FFCFB5.(response).body.$.result['@odata.id']%}
			unknown-source | {%#FFCFB5.(response).body.$.result['name']%}
			unknown-round  | {%#FFCFB5.(response).body.$.result['x']%}
			unknown-round  | {%#FFCFB5.(response).body.$.result[I].id%}
			""")
	void convertGivesTheCauseOfALoopOnlyWhenTheBracketsHaveALetterAndNoNameOfAField(String cause, String old) {
		ObjectNode objects = target("2");
		((ObjectNode) objects.at("/request/body/fields")).put("title", old);

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), users("1"), objects));

		assertThat(converted.causes()).isEqualTo(Map.of(BODY + "/title", cause));
	}

	/// The repair is for the full body, so the reference in it does not count.
	@Test
	void convertGivesTheCauseXmlRequestWhenTheXmlBodyHasAReferenceToAnXmlResponse() {
		ObjectNode objects = withXmlBody(withFields(target("2"), "{ \"title\": \"" + OF_XML + "\" }"));

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), users("1"), objects));

		assertThat(converted.causes()).isEqualTo(Map.of(BODY, "xml-request"));
	}

	@ParameterizedTest(name = "{1} and {2}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			xml-response   ; {%#E6A8D7.(response).body.$.state%} = 'open'  ; <due> > '2026-12-24'
			xml-response   ; {%#E6A8D7.(response).body.$.state%} = 'open'  ; {token} = 'open'
			unknown-source ; {%#00AA11.(response).body.$.state%} = 'open'  ; <tags[*]> Contains <vips[*]>
			unknown-source ; {%#00AA11.(response).body.$.state%} = 'open'  ; <due> > current_date()
			unknown-round  ; {%#FFCFB5.(response).body.$.ids[x]%} = 5      ; <tags[*]> Contains <vips[*]>
			unknown-round  ; {%#FFCFB5.(response).body.$.ids[x]%} = 5      ; {token} = 'open'
			two-lists      ; <tags[*]> Contains <vips[*]>                  ; <due> > '2026-12-24'
			two-lists      ; <tags[*]> Contains <vips[*]>                  ; <due> > current_date()
			two-lists      ; <tags[*]> Contains <vips[*]>                  ; <state> IsTypeOf 'OBJ'
			dates          ; <due> > '2026-12-24'                          ; <state> IsTypeOf 'OBJ'
			dates          ; <due> > current_date()                        ; <state> IsTypeOf 'OBJ'
			""")
	void convertGivesTheFirstCauseOfTheTableInThe2SequencesWhenAConditionHas2Comparisons(String cause, String first,
			String second) {
		assertThat(ConvertedCondition.causeOf(first + " || " + second)).isEqualTo(cause);
		assertThat(ConvertedCondition.causeOf(second + " || " + first)).as("in the other sequence").isEqualTo(cause);
	}

	@ParameterizedTest(name = "{1} and {2}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			xml-response   ; {%#E6A8D7.(response).body.$.due%} > '2026-12-24'      ; '2026-12-24' < {%#E6A8D7.(response).body.$.due%}
			xml-response   ; {%#E6A8D7.(response).body.$.tags[*]%} Contains <vips[*]>  ; <tags[*]> Contains {%#E6A8D7.(response).body.$.vips[*]%}
			unknown-source ; {%#00AA11.(response).body.$.tags[*]%} Contains <vips[*]>  ; <tags[*]> Contains {%#00AA11.(response).body.$.vips[*]%}
			unknown-round  ; {%#FFCFB5.(response).body.$.ids[x]%} > '2026-12-24'   ; '2026-12-24' < {%#FFCFB5.(response).body.$.ids[x]%}
			""")
	void convertGivesTheCauseOfTheReferenceWhenItsComparisonAlsoHasNoRule(String cause, String onTheLeft,
			String onTheRight) {
		assertThat(ConvertedCondition.causeOf(onTheLeft)).isEqualTo(cause);
		assertThat(ConvertedCondition.causeOf(onTheRight)).as("with the reference on the other side").isEqualTo(cause);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{token} > current_date()", "current_date() > {token}", "{token} > '2026-12-24'",
			"'2026-12-24' < {token}" })
	void convertGivesTheCauseDatesWhenTheOtherSideOfTheComparisonHasNoRule(String old) {
		assertThat(ConvertedCondition.causeOf(old)).isEqualTo("dates");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{token} = '2026-12-24'", "{token} = 'current_date()'", "{token} = 'a > 2026-12-24'",
			"{token} = {%#FFCFB5.(response).body.$.current_date%}" })
	void convertGivesTheCauseConditionWhenAComparisonWithoutARuleComparesNoDates(String old) {
		assertThat(ConvertedCondition.causeOf(old)).isEqualTo("condition");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWith2Causes")
	void convertGivesTheFirstCauseOfTheTableInThe2SequencesWhenOldCodeHas2Causes(String causes, String cause,
			ObjectNode first, ObjectNode second) {
		ObjectNode file = withSteps(tickets(), users("1"),
				withFields(target("2"), "{ \"one\": \"a\", \"two\": \"b\" }"));

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(file, first, second));

		assertThat(converted.causes()).isEqualTo(Map.of(BODY + "/one", cause, BODY + "/two", cause));
	}

	static Stream<Arguments> codesWith2Causes() {
		String set = "set(\"limit\", VAR_0);";
		String sum = "RESULT_VAR = VAR_0 + VAR_1;";
		String refOfAVariable = "RESULT_VAR = ref(VAR_0);";
		String refOfAnUnknownColor = "var other = ref(\"" + OF_AN_UNKNOWN_COLOR + "\");";
		return Stream.of(
				arguments("an XML response and Python", "xml-response",
						withLanguage(codeInto("one", sum, OF_XML, CORRECT), "python3"),
						withLanguage(codeInto("two", sum, CORRECT, OF_XML), "python3")),
				arguments("an XML response and a line in another form", "xml-response",
						withVariables(codeInto("one", sum, OF_XML, CORRECT), "// var VAR_0 = " + OF_XML + ";"),
						withVariables(codeInto("two", sum, CORRECT),
								"//var total = " + CORRECT + ";\n//var VAR_0 = " + OF_XML + ";")),
				arguments("an XML response, Python and a line in another form", "xml-response",
						withLanguage(withVariables(codeInto("one", sum, OF_XML), "// var VAR_0 = " + OF_XML + ";"),
								"python3"),
						withLanguage(withVariables(codeInto("two", sum, CORRECT),
								"//var VAR_0 = " + OF_XML + ";\n//var total = " + CORRECT + ";"), "python3")),
				arguments("an XML response without code and a line in another form", "xml-response",
						withVariables(codeInto("one", null, OF_XML), "// var VAR_0 = " + OF_XML + ";"),
						withVariables(codeInto("two", null, CORRECT),
								"//var VAR_0 = " + OF_XML + ";\n//var total = " + CORRECT + ";")),
				arguments("an XML response and set", "xml-response", codeInto("one", set, OF_XML, CORRECT),
						codeInto("two", set, CORRECT, OF_XML)),
				arguments("set and Python", "global-variable-write",
						withLanguage(codeInto("one", set + "\nRESULT_VAR = VAR_0", CORRECT), "python3"),
						withLanguage(codeInto("two", "RESULT_VAR = VAR_0\n" + set, CORRECT), "python3")),
				arguments("set and an unknown color", "global-variable-write",
						codeInto("one", set, OF_AN_UNKNOWN_COLOR, CORRECT),
						codeInto("two", set, CORRECT, OF_AN_UNKNOWN_COLOR)),
				arguments("set and another form of ref", "global-variable-write",
						codeInto("one", set + "\n" + refOfAVariable, CORRECT),
						codeInto("two", refOfAVariable + "\n" + set, CORRECT)),
				arguments("another language and an unknown color", "other-language",
						withLanguage(codeInto("one", sum, OF_AN_UNKNOWN_COLOR, CORRECT), "ruby"),
						withLanguage(codeInto("two", sum, CORRECT, OF_AN_UNKNOWN_COLOR), "ruby")),
				arguments("an unknown color and an unknown letter", "unknown-source",
						codeInto("one", sum, OF_AN_UNKNOWN_COLOR, OF_AN_UNKNOWN_LETTER),
						codeInto("two", sum, OF_AN_UNKNOWN_LETTER, OF_AN_UNKNOWN_COLOR)),
				arguments("an unknown color in ref and another form of ref", "unknown-source",
						codeInto("one", refOfAnUnknownColor + "\n" + refOfAVariable, CORRECT),
						codeInto("two", refOfAVariable + "\n" + refOfAnUnknownColor, CORRECT)),
				arguments("an unknown letter and a call of a variable", "unknown-round",
						codeInto("one", "RESULT_VAR = VAR_1(VAR_0);", OF_AN_UNKNOWN_LETTER, CORRECT),
						codeInto("two", "RESULT_VAR = VAR_1(VAR_0);", CORRECT, OF_AN_UNKNOWN_LETTER)));
	}

	private static ObjectNode codeInto(String field, @Nullable String code, String... references) {
		return fieldBindingFrom(List.of(references), TARGET, "body.$." + field, code);
	}

	private static ObjectNode tickets() {
		return method("0", "tickets.read").put("color", "#FFCFB5");
	}

	private static ObjectNode users(String index) {
		return withXmlResponse(method(index, "users.read").put("color", "#E6A8D7"));
	}

	private static ObjectNode target(String index) {
		return method(index, "objects.make").put("color", TARGET);
	}

}
