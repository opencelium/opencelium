package io.opencelium.core.workflow.legacy;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.execution.script.quickjs.QuickJsScriptEngine;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.COPY;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.fieldBindingFrom;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loop;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loopOver;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loopOverFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loopOverParts;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withEndpoint;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFieldBindings;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withVariables;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withXmlResponse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// `#FFCFB5` is the color of `tickets_read_1`, which gives the lists, and `#9EC798` that of `tickets_close_1`.
class LoopReferenceTest {

	private static final String LIST = "#FFCFB5.(response).body.$.result[]";

	private static final String OBJECT = "{%#FFCFB5.(response).body.$.fields%}";

	private static final String TEXT = "{%#FFCFB5.(response).body.$.names%}";

	private static final String NEW_NOTE = "{ \"title\": \"New\" }";

	private static final String READER = "notes_make_1";

	private static final String TITLE = "/draft/nodes/" + READER + "/request/body/title";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@AutoClose
	private static final QuickJsScriptEngine ENGINE = new QuickJsScriptEngine();

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			for #FFCFB5.(response).body.$.result[]      | {#tickets_read_1.rs.body.$.result[*]}
			for {%#FFCFB5.(response).body.$.result[*]%} | {#tickets_read_1.rs.body.$.result[*]}
			for #FFCFB5.(response).success.result[]     | {#tickets_read_1.rs.body.$.result[*]}
			for #FFCFB5.(response).body.$.result        | {#tickets_read_1.rs.body.$.result}
			for {{global.teams.list[]}}                 | {#global.teams.$.list[*]}
			""")
	void convertGivesTheReferenceInTheItemsWhenTheOldLoopGoesThroughAList(String expression, String items) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), loop("1").put("expression", expression), notes("1_0", "{ \"title\": \"New\" }")));

		assertThat(converted.node("loop_1")).containsEntry("items", items);
		assertThat(converted.stopScripts()).isEmpty();
		assertThat(converted.warnings()).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			for ${ids}                     | {#webhook.body.$.ids} orElse {#webhook.query.$.ids}
			for ${ids:array}               | {#webhook.body.$.ids} orElse {#webhook.query.$.ids}
			for ${ids:object}              | {#webhook.body.$.ids} orElse {#webhook.query.$.ids}
			for ${$ids:array}              | {#webhook.body.$['$ids']} orElse {#webhook.query.$['$ids']}
			for ${ticket.ids}              | {#webhook.body.$.ticket.ids}
			for ${ticket.ids:array}        | {#webhook.body.$.ticket.ids}
			for ${tickets[0].ids:array}    | {#webhook.body.$.tickets[0].ids}
			for ${tickets[i].ids:array}    | {#webhook.body.$.tickets[{#loop_1.index}].ids}
			""")
	void convertGivesTheExpressionInTheItemsWhenTheOldLoopGoesThroughAWebhookValueThatCanBeAList(String expression,
			String items) {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), loopOver("1", "i", LIST),
				loop("1_0").put("iterator", "j").put("expression", expression),
				notes("1_0_0", "{ \"title\": \"New\" }")));

		assertThat(converted.node("loop_2")).containsEntry("items", items);
		assertThat(converted.stopScripts()).isEmpty();
		assertThat(converted.warnings()).isEmpty();
	}

	/// A path of a workflow has 500 characters or less, with its start `body.$`. So only a save refuses the shorter
	/// name.
	@ParameterizedTest(name = "{0} characters")
	@CsvSource({ "495, refused", "600, unknown-source" })
	void convertGivesAStopScriptOnlyInTheItemsWithTheLongNameWhenLoopsGoThroughWebhookValues(int length,
			String cause) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(loopOver("0", "i", "${ids:array}"), notes("0_0", "{ \"title\": \"New\" }"),
					loopOver("1", "i", "${" + "a".repeat(length) + ":array}"), notes("1_0", "{ \"title\": \"New\" }")));

		assertThat(converted.node("loop_1")).containsEntry("items",
				"{#webhook.body.$.ids} orElse {#webhook.query.$.ids}");
		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/loop_2/items");
		assertThat(converted.warningTuples())
			.containsExactly(tuple("loop_2", "/draft/nodes/loop_2/items", "stop-script"));
		assertThat(converted.causes()).isEqualTo(Map.of("/draft/nodes/loop_2/items", cause));
	}

	@Test
	void convertPermitsAMissingListWhenTheMethodOfTheListIsInAnIfBeforeTheLoop() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(condition("0"),
				method("0_0", "tickets.read").put("color", "#FFCFB5"), loopOver("1", "i", LIST),
				notes("1_0", "{ \"title\": \"New\" }")));

		assertThat(converted.node("loop_1")).containsEntry("items", "{#tickets_read_1.rs.body.$.result[*]?}");
	}

	/// A save refuses some of these references, and no stop script can stand before a LOOP. The old engine reads no text
	/// with a separator whose reference has no braces.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "for #00AA11.(response).body.$.result[]", "for #FFCFB5.(response).fail.result[]",
			"for #7A7A7A.(response).body.$.result[]", "for #9EC798.(response).body.$.result[]",
			"for #FFCFB5.(response).body.$.result[k].items[]", "for #FFCFB5.(response).body.$.result[] or more",
			"for 5", "for ${ids:string}", "for ${ids:number}", "for ${ids:integer}", "for ${ids:boolean}",
			"for ${ids:array} or more", "for ${}", "#FFCFB5.(response).body.$.names SplitString ';'" })
	void convertGivesAStopScriptInTheItemsWhenTheListOfTheLoopHasNoRule(String expression) {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), loopOver("1", "i", LIST), close("1_0"),
				loop("2").put("iterator", "k").put("expression", expression), notes("2_0", "{ \"title\": \"New\" }"),
				method("3", "tickets.find").put("color", "#7A7A7A")));

		assertThat(converted.node("loop_1")).containsEntry("items", "{#tickets_read_1.rs.body.$.result[*]}");
		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/loop_2/items");
		assertThat(converted.stopScripts().get("/draft/nodes/loop_2/items")).contains("// " + expression);
		assertThat(converted.warningTuples())
			.containsExactly(tuple("loop_2", "/draft/nodes/loop_2/items", "stop-script"));
	}

	/// A path of a workflow has 500 characters or less.
	@Test
	void convertGivesAStopScriptInTheItemsWhenThePathOfTheListIsTooLong() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), loopOver("1", "i", LIST),
				loopOver("2", "i", "#FFCFB5.(response).body.$." + "a".repeat(600) + "[]"),
				notes("2_0", "{ \"title\": \"New\" }")));

		assertThat(converted.node("loop_1")).containsEntry("items", "{#tickets_read_1.rs.body.$.result[*]}");
		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/loop_2/items");
		assertThat(converted.causes()).isEqualTo(Map.of("/draft/nodes/loop_2/items", "unknown-source"));
	}

	@Test
	void convertGivesTheIndexOfTheLoopWhenTheReferenceHasTheLetterOfALoopAroundTheReader() {
		ObjectNode reader = withEndpoint(notes("1_1_0", """
				{ "title": "#FFCFB5.(response).body.$.result[i].items[j].name",
				  "root": "#FFCFB5.(response).body.$.[i].name", "all": "#FFCFB5.(response).success.result[i].items[].id",
				  "team": "{{global.teams.list[j]}}" }"""),
				"{url}/tickets/{%#FFCFB5.(response).body.$.result[i].id%}/notes");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), loopOver("1", "i", LIST), condition("1_0"),
					loopOver("1_1", "j", "#FFCFB5.(response).body.$.result[i].items[]"), reader));

		assertThat(converted.node("loop_2")).as("the LOOP in the LOOP")
			.containsEntry("items", "{#tickets_read_1.rs.body.$.result[{#loop_1.index}].items[*]}");
		assertThat(converted.node(READER)).containsEntry("url",
				"{url}/tickets/{#tickets_read_1.rs.body.$.result[{#loop_1.index}].id}/notes");
		assertThat(converted.fieldsOfTheBody(READER))
			.containsEntry("title",
					"{#tickets_read_1.rs.body.$.result[{#loop_1.index}].items[{#loop_2.index}].name}")
			.containsEntry("root", "{#tickets_read_1.rs.body.$[{#loop_1.index}].name}")
			.containsEntry("all", "{#tickets_read_1.rs.body.$.result[{#loop_1.index}].items[*].id}")
			.containsEntry("team", "{#global.teams.$.list[{#loop_2.index}]}");
		assertThat(converted.stopScripts()).isEmpty();
	}

	/// The old engine takes the first LOOP with the letter, from the outer LOOP to the inner one.
	@Test
	void convertGivesTheIndexOfTheOuterLoopWhen2LoopsAroundTheReaderHaveTheLetter() {
		String fields = "{ \"id\": \"#FFCFB5.(response).body.$.result[i].id\" }";

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), loopOver("1", "i", LIST), loopOver("1_0", "i", LIST), notes("1_0_0", fields),
					loopOver("1_0_1", "i", "#FFCFB5.(response).body.$.result[i].items[]"), notes("1_0_1_0", fields)));

		assertThat(converted.fieldsOfTheBody("notes_make_1")).as("in the inner LOOP")
			.containsEntry("id", "{#tickets_read_1.rs.body.$.result[{#loop_1.index}].id}");
		assertThat(converted.node("loop_3")).as("the third LOOP")
			.containsEntry("items", "{#tickets_read_1.rs.body.$.result[{#loop_1.index}].items[*]}");
		assertThat(converted.fieldsOfTheBody("notes_make_2")).as("in the third LOOP")
			.containsEntry("id", "{#tickets_read_1.rs.body.$.result[{#loop_1.index}].id}");
		assertThat(converted.stopScripts()).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "forin " + OBJECT, TEXT + " SplitString ';'" })
	void convertGivesAStopScriptWhenTheOuterLoopWithTheLetterIsNotOneWithFor(String expression) {
		ObjectNode reader = notes("1_0_0_0", """
				{ "title": "#FFCFB5.(response).body.$.result[i].id", "id": "#FFCFB5.(response).body.$.result[m].id" }""");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), loop("1").put("iterator", "i").put("expression", expression),
					loopOver("1_0", "i", LIST), loopOver("1_0_0", "m", LIST), reader));

		assertThat(converted.warningTuples()).containsExactly(tuple(READER, TITLE, "stop-script"));
		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id",
				"{#tickets_read_1.rs.body.$.result[{#loop_3.index}].id}");
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			an unknown letter                     | #FFCFB5.(response).body.$.result[x].id
			the letter of a finished LOOP         | #FFCFB5.(response).body.$.result[i].id
			the letter of a LOOP with forin       | #FFCFB5.(response).body.$.result[k].id
			the letter of a LOOP with SplitString | #FFCFB5.(response).body.$.result[s].id
			""")
	void convertGivesAStopScriptWhenTheLetterIsNotOfALoopWithForAroundTheReader(String rule, String old) {
		ObjectNode reader = notes("2_0_0_0",
				"{ \"title\": \"" + old + "\", \"id\": \"#FFCFB5.(response).body.$.result[m].id\" }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), loopOver("1", "i", LIST),
				loopOverFields("2", "k", OBJECT), loopOverParts("2_0", "s", TEXT, ";"), loopOver("2_0_0", "m", LIST),
				reader));

		assertThat(converted.warningTuples()).containsExactly(tuple(READER, TITLE, "stop-script"));
		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id",
				"{#tickets_read_1.rs.body.$.result[{#loop_4.index}].id}");
	}

	@Test
	void convertReadsTheOwnRoundWithoutASelectorWhenTheMethodAndTheReaderAreInTheSameLoop() {
		String fields = "{ \"id\": \"#9EC798.(response).body.$.id\" }";

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), loopOver("1", "i", LIST), close("1_0"),
				notes("1_1", fields), loopOver("1_2", "j", LIST), notes("1_2_0", fields)));

		assertThat(converted.fieldsOfTheBody("notes_make_1")).as("in the same LOOP")
			.containsEntry("id", "{#tickets_close_1.rs.body.$.id}");
		assertThat(converted.fieldsOfTheBody("notes_make_2")).as("in a LOOP in this LOOP")
			.containsEntry("id", "{#tickets_close_1.rs.body.$.id}");
		assertThat(converted.stopScripts()).isEmpty();
	}

	@Test
	void convertPermitsAMissingValueWithoutASelectorWhenOnlyTheIfOfTheMethodIsNotAroundTheReader() {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), loopOver("1", "i", LIST), condition("1_0"), close("1_0_0"),
					notes("1_1", "{ \"id\": \"#9EC798.(response).body.$.id\" }")));

		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id", "{#tickets_close_1.rs.body.$.id?}");
		assertThat(converted.stopScripts()).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("readersOfAFinishedLoop")
	void convertReadsTheRoundWithTheSameNumberWhenTheReaderIsInAnotherLoop(String rule, ObjectNode file, String id) {
		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id", id);
	}

	static Stream<Arguments> readersOfAFinishedLoop() {
		String fields = "{ \"id\": \"#9EC798.(response).body.$.id\" }";
		return Stream.of(
				arguments("another LOOP",
						withSteps(tickets(), loopOver("1", "i", LIST), close("1_0"), loopOver("2", "i", LIST),
								notes("2_0", fields)),
						"{#tickets_close_1[{#loop_2.index}].rs.body.$.id?}"),
				arguments("2 LOOPs in each other, and 2 others",
						withSteps(tickets(), loopOver("1", "i", LIST), loopOver("1_0", "j", LIST), close("1_0_0"),
								loopOver("2", "i", LIST), loopOver("2_0", "j", LIST), notes("2_0_0", fields)),
						"{#tickets_close_1[{#loop_3.index}][{#loop_4.index}].rs.body.$.id?}"),
				arguments("2 LOOPs in the LOOP around the 2 methods",
						withSteps(tickets(), loopOver("1", "i", LIST), loopOver("1_0", "j", LIST), close("1_0_0"),
								loopOver("1_1", "j", LIST), notes("1_1_0", fields)),
						"{#tickets_close_1[{#loop_3.index}].rs.body.$.id?}"),
				arguments("a reader in 1 more LOOP than the method",
						withSteps(tickets(), loopOver("1", "i", LIST), close("1_0"), loopOver("2", "i", LIST),
								loopOver("2_0", "j", LIST), notes("2_0_0", fields)),
						"{#tickets_close_1[{#loop_2.index}].rs.body.$.id?}"),
				arguments("a finished LOOP in an IF",
						withSteps(tickets(), condition("1"), loopOver("1_0", "i", LIST), close("1_0_0"),
								loopOver("2", "i", LIST), notes("2_0", fields)),
						"{#tickets_close_1[{#loop_2.index}].rs.body.$.id?}"),
				arguments("the letter of the other LOOP",
						withSteps(tickets(), loopOver("1", "i", LIST), close("1_0"), loopOver("2", "k", LIST),
								notes("2_0", "{ \"id\": \"#9EC798.(response).body.$.items[k].id\" }")),
						"{#tickets_close_1[{#loop_2.index}].rs.body.$.items[{#loop_2.index}].id?}"));
	}

	/// A request without the ID can change another object.
	@Test
	void convertPermitsNoMissingValueInThePathOfTheUrlWhenTheReaderIsInAnotherLoop() {
		ObjectNode reader = withEndpoint(notes("2_0", "{ \"title\": \"New\" }"),
				"{url}/notes/{%#9EC798.(response).body.$.id%}?from={%#9EC798.(response).body.$.id%}");

		ConvertedTemplate converted = ConvertedTemplate.of(
				withSteps(tickets(), loopOver("1", "i", LIST), close("1_0"), loopOver("2", "i", LIST), reader));

		assertThat(converted.node(READER)).containsEntry("url",
				"{url}/notes/{#tickets_close_1[{#loop_2.index}].rs.body.$.id}");
		assertThat(ConvertedTemplate.objectOf(converted.requestOf(READER).get("query"))).containsEntry("from",
				"{#tickets_close_1[{#loop_2.index}].rs.body.$.id?}");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("readersWithoutALoopAtTheSameDepth")
	void convertGivesAStopScriptWhenTheReaderHasNoLoopAtTheDepthOfTheFinishedLoop(String rule, ObjectNode file) {
		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.stopScripts()).containsOnlyKeys(TITLE);
		assertThat(converted.warningTuples()).containsExactly(tuple(READER, TITLE, "stop-script"));
		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id", "{#tickets_read_1.rs.body.$.id}");
	}

	static Stream<Arguments> readersWithoutALoopAtTheSameDepth() {
		String fields = """
				{ "title": "#9EC798.(response).body.$.id", "id": "#FFCFB5.(response).body.$.id" }""";
		return Stream.of(
				arguments("a reader after the LOOP",
						withSteps(tickets(), loopOver("1", "i", LIST), close("1_0"), notes("2", fields))),
				arguments("a reader in 1 LOOP and a method in 2",
						withSteps(tickets(), loopOver("1", "i", LIST), loopOver("1_0", "j", LIST), close("1_0_0"),
								loopOver("2", "i", LIST), notes("2_0", fields))),
				arguments("a reader in the outer LOOP, after the inner LOOP",
						withSteps(tickets(), loopOver("1", "i", LIST), loopOver("1_0", "j", LIST), close("1_0_0"),
								notes("1_1", fields))));
	}

	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{#tickets_read_1.rs.body.$.fields}               | #FFCFB5.(response).body.$.fields
			{#tickets_read_1.rs.body.$.fields}               | {%#FFCFB5.(response).body.$.fields%}
			{#tickets_read_1.rs.body.$.fields}               | {%#FFCFB5.(response).success.fields%}
			{#tickets_read_1.rq.body.$.fields}               | {%#FFCFB5.(request).body.$.fields%}
			{#tickets_read_1.rs.body.$.result[0]['$fields']} | {%#FFCFB5.(response).body.$.result[0].$fields%}
			{#global.limits}                                 | {{global.limits}}
			{#global.limits.$.teams}                         | {{global.limits.teams}}
			""")
	void convertGivesTheEntriesOfTheObjectInTheItemsWhenTheOldLoopHasForin(String reference, String old) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), loopOverFields("1", "k", old), notes("1_0", NEW_NOTE)));

		assertThat(converted.node("loop_1")).containsEntry("items", "entries(" + reference + ")");
		assertThat(converted.scripts()).isEmpty();
		assertThat(converted.warnings()).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{%#FFCFB5.(response).body.$.names%}           | {#tickets_read_1.rs.body.$.names}
			{%#FFCFB5.(response).success.names%}          | {#tickets_read_1.rs.body.$.names}
			{%#FFCFB5.(response).body.$.result[0].names%} | {#tickets_read_1.rs.body.$.result[0].names}
			{%#FFCFB5.(response).header.$.X-Names%}       | {#tickets_read_1.rs.header.$.X-Names}
			{{global.names}}                              | {#global.names}
			""")
	void convertGivesAScriptWithTheTextAsItsInputInTheItemsWhenTheOldLoopHasSplitString(String old, String reference) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), loopOverParts("1", "s", old, ";"), notes("1_0", NEW_NOTE)));

		assertThat(converted.warnings()).isEmpty();
		assertThat(converted.scripts()).containsOnlyKeys("/draft/nodes/loop_1/items");
		assertThat(converted.inputsOfTheItems("loop_1")).containsExactly(reference);
	}

	/// The old engine removes the spaces around the separator. It gives no round for an empty text and for `null`.
	@ParameterizedTest(name = "{0} in {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			;    | "a;;b;;"      | [ "a", "", "b" ]
			;    | "a;b"         | [ "a", "b" ]
			;    | ";a"          | [ "", "a" ]
			;    | " a ; b "     | [ " a ", " b " ]
			;    | "a,b"         | [ "a,b" ]
			;    | ""            | []
			;    | null          | []
			;    | ";"           | []
			;    | ";;;"         | []
			-    | "web-01-"     | [ "web", "01" ]
			_    | "web_01"      | [ "web", "01" ]
			::   | "a::b:c::::"  | [ "a", "b:c" ]
			`, ` | "a, b"        | [ "a", " b" ]
			""")
	@Timeout(60)
	void theConvertedItemsGiveThePartsOfTheTextWhenTheOldLoopHasSplitString(String separator, String text,
			String parts) {
		ConvertedTemplate converted = ConvertedTemplate.of(
				withSteps(tickets(), loopOverParts("1", "s", TEXT, separator), notes("1_0", NEW_NOTE)),
				Optional.of(ENGINE));

		assertThat(converted.warnings()).isEmpty();
		assertThat(converted.scripts()).containsOnlyKeys("/draft/nodes/loop_1/items");
		assertThat(ConvertedScript.resultOf(converted.scripts().get("/draft/nodes/loop_1/items"),
				Map.of("{#tickets_read_1.rs.body.$.names}", text), ENGINE))
			.isEqualTo(JSON.readTree(parts));
	}

	/// The old engine reads a separator as a regular expression. It removes the spaces around it, so a space is an empty
	/// separator.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "|", ".", "\\", "\\s", "*", "+", "?", "(", ")", "[", "{", "^", "$", "||", "a|b", ";.", "", " " })
	void convertGivesAStopScriptInTheItemsWhenTheSeparatorIsEmptyOrHasASpecialCharacter(String separator) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), loopOverParts("1", "s", TEXT, ";"), notes("1_0", NEW_NOTE),
					loopOverParts("2", "s", TEXT, separator),
					notes("2_0", "{ \"title\": \"#FFCFB5.(response).body.$.names[s]~\" }")));

		assertThat(converted.warningTuples())
			.containsExactly(tuple("loop_2", "/draft/nodes/loop_2/items", "stop-script"));
		assertThat(converted.fieldsOfTheBody("notes_make_2")).containsEntry("title", "{#loop_2.item}");
		assertThat(codeOf(converted, "/draft/nodes/loop_2/items"))
			.contains("// " + TEXT + " SplitString '" + separator + "'\n");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "forin {%#00AA11.(response).body.$.fields%}", "forin {%#FFCFB5.(response).fail.fields%}",
			"forin " + OBJECT + " or more", "forin 5", "forin ", "forin ${}", "forin ${fields:object} or more",
			"forin ${fields:string}", "forin ${fields:number}", "forin ${fields:integer}", "forin ${fields:boolean}",
			"{%#00AA11.(response).body.$.names%} SplitString ';'", TEXT + " SplitString", "SplitString ';'",
			"'a;b' SplitString ';'", "5 " + TEXT + " SplitString ';'", TEXT + " SplitString ';' or more",
			TEXT + " SplitString ;", TEXT + " SplitString \";\"" })
	void convertGivesAStopScriptInTheItemsWhenTheOldLoopHasAnotherFormOrAReferenceWithoutARule(String expression) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), loopOverFields("1", "k", OBJECT), notes("1_0", NEW_NOTE),
					loopOverParts("2", "s", TEXT, ";"), notes("2_0", NEW_NOTE),
					loop("3").put("iterator", "k").put("expression", expression), notes("3_0", NEW_NOTE)));

		assertThat(converted.warningTuples())
			.containsExactly(tuple("loop_3", "/draft/nodes/loop_3/items", "stop-script"));
		assertThat(codeOf(converted, "/draft/nodes/loop_3/items")).contains("// " + expression);
	}

	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{#loop_1.item.$.key}                                  | #FFCFB5.(response).body.$.fields['k']~
			{#loop_1.item.$.key}                                  | {%#FFCFB5.(response).body.$.fields['k']~%}
			{#loop_1.item.$.key}                                  | #FFCFB5.(response).success.fields['k']~
			{#loop_1.item.$.value}                                | #FFCFB5.(response).body.$.fields['k']
			{#loop_1.item.$.value}                                | {%#FFCFB5.(response).body.$.fields['k']%}
			{#loop_1.item.$.value}                                | #FFCFB5.(response).success.fields['k']
			{#loop_1.item.$.value.name}                           | #FFCFB5.(response).body.$.fields['k'].name
			{#loop_1.item.$.value.teams[0].id}                    | #FFCFB5.(response).body.$.fields['k'].teams[0].id
			{#loop_1.item.$.value.teams[*].id}                    | #FFCFB5.(response).body.$.fields['k'].teams[].id
			{#loop_1.item.$.value['amp:id']}                      | #FFCFB5.(response).body.$.fields['k'].amp:id
			See {#loop_1.item.$.key}: {#loop_1.item.$.value.name} | See {%#FFCFB5.(response).body.$.fields['k']~%}: {%#FFCFB5.(response).body.$.fields['k'].name%}
			""")
	void convertGivesTheNameOrTheValueOfTheFieldWhenTheReferenceReadsTheObjectOfTheLoop(String reference, String old) {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), loopOverFields("1", "k", OBJECT),
				notes("1_0", "{ \"title\": \"" + old + "\" }")));

		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("title", reference);
		assertThat(converted.scripts()).isEmpty();
		assertThat(converted.warnings()).isEmpty();
	}

	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{#loop_1.item}      | #FFCFB5.(response).body.$.names[s]~
			{#loop_1.item}      | {%#FFCFB5.(response).body.$.names[s]~%}
			{#loop_1.item}      | #FFCFB5.(response).success.names[s]~
			See {#loop_1.item}. | See {%#FFCFB5.(response).body.$.names[s]~%}.
			""")
	void convertGivesThePartOfTheTextWhenTheReferenceReadsTheTextOfTheLoop(String reference, String old) {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), loopOverParts("1", "s", TEXT, ";"),
				notes("1_0", "{ \"title\": \"" + old + "\" }")));

		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("title", reference);
		assertThat(converted.warnings()).isEmpty();
	}

	@Test
	void convertGivesTheElementOfTheLoopWhenTheLoopAndTheReferenceReadTheSameGlobalVariable() {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(loopOverFields("0", "k", "{{global.limits}}"), loopOverParts("0_0", "s", "{{global.names}}", ";"),
					notes("0_0_0", """
							{ "key": "{{global.limits['k']~}}", "max": "{{global.limits['k'].max}}",
							  "name": "{{global.names[s]~}}" }""")));

		assertThat(converted.fieldsOfTheBody(READER)).isEqualTo(
				Map.of("key", "{#loop_1.item.$.key}", "max", "{#loop_1.item.$.value.max}", "name", "{#loop_2.item}"));
		assertThat(converted.warnings()).isEmpty();
	}

	@Test
	void convertGivesTheElementOfEachLoopWhenALoopGoesThroughTheFieldsOfAnElementOfAnotherLoop() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), loopOver("1", "i", LIST),
				loopOverFields("1_0", "k", "{%#FFCFB5.(response).body.$.result[i].fields%}"),
				loopOverFields("1_0_0", "m", "{%#FFCFB5.(response).body.$.result[i].fields['k']%}"),
				notes("1_0_0_0", """
						{ "id": "#FFCFB5.(response).body.$.result[i].id",
						  "outer": "#FFCFB5.(response).body.$.result[i].fields['k']~",
						  "inner": "#FFCFB5.(response).body.$.result[i].fields['k']['m']~",
						  "value": "#FFCFB5.(response).body.$.result[i].fields['k']['m'].name" }""")));

		assertThat(converted.node("loop_2")).containsEntry("items",
				"entries({#tickets_read_1.rs.body.$.result[{#loop_1.index}].fields})");
		assertThat(converted.node("loop_3")).containsEntry("items", "entries({#loop_2.item.$.value})");
		assertThat(converted.fieldsOfTheBody(READER))
			.isEqualTo(Map.of("id", "{#tickets_read_1.rs.body.$.result[{#loop_1.index}].id}", "outer",
					"{#loop_2.item.$.key}", "inner", "{#loop_3.item.$.key}", "value", "{#loop_3.item.$.value.name}"));
		assertThat(converted.warnings()).isEmpty();
	}

	@Test
	void convertGivesTheElementOfEachLoopWhenTheListAndTheTextOfTheInnerLoopsAreInTheValueOfAField() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), loopOverFields("1", "k", OBJECT),
				loopOver("1_0", "j", "{%#FFCFB5.(response).body.$.fields['k'].teams[]%}"),
				notes("1_0_0", "{ \"id\": \"#FFCFB5.(response).body.$.fields['k'].teams[j].id\" }"),
				loopOverParts("1_1", "s", "{%#FFCFB5.(response).body.$.fields['k'].names%}", ";"), notes("1_1_0", """
						{ "key": "#FFCFB5.(response).body.$.fields['k']~",
						  "name": "#FFCFB5.(response).body.$.fields['k'].names[s]~" }""")));

		assertThat(converted.node("loop_2")).containsEntry("items", "{#loop_1.item.$.value.teams[*]}");
		assertThat(converted.fieldsOfTheBody("notes_make_1")).containsEntry("id",
				"{#loop_1.item.$.value.teams[{#loop_2.index}].id}");
		assertThat(converted.inputsOfTheItems("loop_3")).containsExactly("{#loop_1.item.$.value.names}");
		assertThat(converted.fieldsOfTheBody("notes_make_2"))
			.isEqualTo(Map.of("key", "{#loop_1.item.$.key}", "name", "{#loop_3.item}"));
		assertThat(converted.warnings()).isEmpty();
	}

	/// The old engine takes the first LOOP with the letter, so the second reference reads the name of a field of another
	/// object.
	@Test
	void convertGivesAStopScriptWhenTheOuterLoopWithTheLetterGoesThroughAnotherObject() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), loopOverFields("1", "k", OBJECT),
				loopOverFields("1_0", "k", "{%#FFCFB5.(response).body.$.others%}"), notes("1_0_0", """
						{ "id": "#FFCFB5.(response).body.$.fields['k']~",
						  "title": "#FFCFB5.(response).body.$.others['k']~" }""")));

		assertThat(converted.node("loop_2")).containsEntry("items", "entries({#tickets_read_1.rs.body.$.others})");
		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id", "{#loop_1.item.$.key}");
		assertThat(converted.warningTuples()).containsExactly(tuple(READER, TITLE, "stop-script"));
	}

	/// `k` is the letter of the LOOP with `forin`, `s` that of the LOOP with `SplitString`, and `i` that of the LOOP with
	/// `for`.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			the name in another object       | #FFCFB5.(response).body.$.others['k']~
			the value in another object      | #FFCFB5.(response).body.$.others['k'].id
			an object in the object          | #FFCFB5.(response).body.$.fields.team['k']
			the object of the request        | #FFCFB5.(request).body.$.fields['k']
			the object of another method     | #7A7A7A.(response).body.$.fields['k']
			a global variable                | {{global.fields['k']}}
			a part of another text           | #FFCFB5.(response).body.$.others[s]~
			a part of the text of a request  | #FFCFB5.(request).body.$.names[s]~
			the name in a text               | #FFCFB5.(response).body.$.names['s']~
			the value in a text              | #FFCFB5.(response).body.$.names['s']
			a part of an object              | #FFCFB5.(response).body.$.fields[k]~
			an element of an object          | #FFCFB5.(response).body.$.fields[k]
			an element of a text             | #FFCFB5.(response).body.$.names[s]
			a part of a list                 | #FFCFB5.(response).body.$.result[i]~
			the name in a list               | #FFCFB5.(response).body.$.result['i']~
			the value in a list              | #FFCFB5.(response).body.$.result['i']
			the name with an unknown letter  | #FFCFB5.(response).body.$.fields['x']~
			the value with an unknown letter | #FFCFB5.(response).body.$.fields['x']
			the part with an unknown letter  | #FFCFB5.(response).body.$.names[x]~
			each name                        | #FFCFB5.(response).body.$.fields['*']~
			each part                        | #FFCFB5.(response).body.$.names[*]~
			a part by its number             | #FFCFB5.(response).body.$.names[0]~
			""")
	void convertGivesAStopScriptWhenTheReferenceDoesNotFitTheLoopOfItsLetter(String rule, String old) {
		ConvertedTemplate converted = ConvertedTemplate.of(withAReaderInTheLoops(old));

		assertThatOnlyTheTitleIsAStopScript(converted);
		assertThat(codeOf(converted, TITLE)).contains("// " + old + "\n");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "#FFCFB5.(response).body.$.fields['k']~.id", "#FFCFB5.(response).body.$.fields['k']~[0]",
			"#FFCFB5.(response).body.$.names[s]~.id" })
	void convertGivesAStopScriptWhenAPathFollowsTheNameOrThePart(String old) {
		assertThatOnlyTheTitleIsAStopScript(ConvertedTemplate.of(withAReaderInTheLoops(old)));
	}

	@Test
	void convertGivesAStopScriptWhenTheReaderIsAfterTheLoopOfTheElement() {
		String fields = """
				{ "title": "#FFCFB5.(response).body.$.fields['k'].name" }""";

		ConvertedTemplate converted = ConvertedTemplate.of(
				withSteps(tickets(), loopOverFields("1", "k", OBJECT), notes("1_0", fields), notes("2", fields)));

		assertThat(converted.fieldsOfTheBody("notes_make_1")).containsEntry("title", "{#loop_1.item.$.value.name}");
		assertThat(converted.warningTuples())
			.containsExactly(tuple("notes_make_2", "/draft/nodes/notes_make_2/request/body/title", "stop-script"));
	}

	/// The reference in the items permits a missing object, and the one in the path of the URL does not.
	@Test
	void convertGivesTheElementAlsoInThePathOfTheUrlWhenTheMethodOfTheObjectIsInAnIfBeforeTheLoop() {
		ObjectNode reader = withEndpoint(notes("1_0", NEW_NOTE), "{url}/fields/{%#FFCFB5.(response).body.$.fields['k']~%}"
				+ "?value={%#FFCFB5.(response).body.$.fields['k'].name%}");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(condition("0", "{{global.sync}} = 'on'"),
				method("0_0", "tickets.read").put("color", "#FFCFB5"), loopOverFields("1", "k", OBJECT), reader));

		assertThat(converted.node("loop_1")).containsEntry("items", "entries({#tickets_read_1.rs.body.$.fields?})");
		assertThat(converted.node(READER)).containsEntry("url", "{url}/fields/{#loop_1.item.$.key}");
		assertThat(ConvertedTemplate.objectOf(converted.requestOf(READER).get("query"))).containsEntry("value",
				"{#loop_1.item.$.value.name}");
		assertThat(converted.warnings()).isEmpty();
	}

	@Test
	void convertGivesTheElementOfTheLoopWhenAFieldBindingCopiesItOrHasItAsAVariable() {
		String color = "#9EC798";
		String key = "#FFCFB5.(response).body.$.fields['k']~";
		String value = "#FFCFB5.(response).body.$.fields['k'].name";
		String part = "#FFCFB5.(response).body.$.names[s]~";
		ObjectNode file = withSteps(tickets(), loopOverFields("1", "k", OBJECT), loopOverParts("1_0", "s", TEXT, ";"),
				notes("1_0_0", "{ \"key\": \"a\", \"value\": \"b\", \"part\": \"c\", \"title\": \"d\" }").put("color",
						color));

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(file,
				fieldBindingFrom(List.of(key), color, "body.$.key", COPY),
				fieldBindingFrom(List.of(value), color, "body.$.value", COPY),
				withVariables(fieldBindingFrom(List.of(part), color, "body.$.part", COPY), null),
				fieldBindingFrom(List.of(key, value, part), color, "body.$.title",
						"RESULT_VAR = VAR_0 + VAR_1 + VAR_2;")));

		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("key", "{#loop_1.item.$.key}")
			.containsEntry("value", "{#loop_1.item.$.value.name}")
			.containsEntry("part", "{#loop_2.item}");
		assertThat(converted.scripts().get(TITLE)).containsEntry("inputs", Map.of("VAR_0", "{#loop_1.item.$.key}", "VAR_1",
				"{#loop_1.item.$.value.name}", "VAR_2", "{#loop_2.item}"));
		assertThat(converted.warnings()).isEmpty();
	}

	/// `#7A7A7A` is the color of a method that answers XML, and `#9EC798` that of a method in a finished LOOP.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			xml-response   | for #7A7A7A.(response).body.$.result[]
			xml-response   | forin {%#7A7A7A.(response).body.$.fields%}
			xml-response   | {%#7A7A7A.(response).body.$.names%} SplitString ';'
			unknown-source | for #00AA11.(response).body.$.result[]
			unknown-source | forin {%#00AA11.(response).body.$.fields%}
			unknown-source | {%#00AA11.(response).body.$.names%} SplitString ';'
			unknown-round  | for #9EC798.(response).body.$.result[]
			unknown-round  | for #FFCFB5.(response).body.$.result[k].items[]
			list           | for 5
			list           | for ${ids:string}
			list           | forin ${fields:number}
			list           | forin {%#FFCFB5.(response).body.$.fields%} or more
			list           | {%#FFCFB5.(response).body.$.names%} SplitString '.'
			list           | 'a;b' SplitString ';'
			""")
	void convertGivesTheCauseInTheItemsWhenTheOldLoopHasNoRule(String cause, String expression) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), withXmlResponse(method("1", "tickets.find").put("color", "#7A7A7A")),
					loopOver("2", "i", LIST), close("2_0"), loop("3").put("iterator", "k").put("expression", expression),
					notes("3_0", NEW_NOTE)));

		assertThat(converted.causes()).isEqualTo(Map.of("/draft/nodes/loop_2/items", cause));
	}

	@Test
	void convertGivesTheCauseListWhenTheExpressionOfTheLoopIsNoText() {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(loop("0").put("expression", 5), notes("0_0", NEW_NOTE)));

		assertThat(converted.causes()).isEqualTo(Map.of("/draft/nodes/loop_1/items", "list"));
	}

	@Test
	void convertGivesTheCauseXmlResponseInTheLoopWhenTheLoopAndTheReferenceReadAnXmlResponse() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(withXmlResponse(tickets()),
				loopOver("1", "i", LIST), loopOverFields("1_0", "k", OBJECT), loopOverParts("1_0_0", "s", TEXT, ";"),
				notes("1_0_0_0", """
						{ "id": "#FFCFB5.(response).body.$.result[i].id",
						  "key": "#FFCFB5.(response).body.$.fields['k']~",
						  "name": "#FFCFB5.(response).body.$.names[s]~", "title": "New" }""")));

		String body = "/draft/nodes/" + READER + "/request/body";
		assertThat(converted.causes()).isEqualTo(Map.of("/draft/nodes/loop_1/items", "xml-response",
				"/draft/nodes/loop_2/items", "xml-response", "/draft/nodes/loop_3/items", "xml-response", body + "/id",
				"xml-response", body + "/key", "xml-response", body + "/name", "xml-response"));
	}

	/// `k` is the letter of the LOOP with `forin`, `s` that of the LOOP with `SplitString`, and `i` that of the LOOP with
	/// `for`.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			an unknown letter                | #FFCFB5.(response).body.$.result[x].id
			the letter of an object          | #FFCFB5.(response).body.$.result[k].id
			the letter of a text             | #FFCFB5.(response).body.$.result[s].id
			the name in another object       | #FFCFB5.(response).body.$.others['k']~
			the value in another object      | #FFCFB5.(response).body.$.others['k'].id
			the object of the request        | #FFCFB5.(request).body.$.fields['k']
			the object of another method     | #7A7A7A.(response).body.$.fields['k']
			a global variable                | {{global.fields['k']}}
			a part of another text           | #FFCFB5.(response).body.$.others[s]~
			the name with an unknown letter  | #FFCFB5.(response).body.$.fields['x']~
			the value with an unknown letter | #FFCFB5.(response).body.$.fields['x']
			the part with an unknown letter  | #FFCFB5.(response).body.$.names[x]~
			""")
	void convertGivesTheCauseUnknownRoundWhenTheLetterIsUnknownOrItsLoopGoesThroughOtherData(String rule,
			String old) {
		assertThat(ConvertedTemplate.of(withAReaderInTheLoops(old)).causes()).isEqualTo(Map.of(TITLE, "unknown-round"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("readersWithoutALoopAtTheSameDepth")
	void convertGivesTheCauseUnknownRoundWhenTheLoopOfTheMethodIsNotAroundTheReader(String rule, ObjectNode file) {
		assertThat(ConvertedTemplate.of(file).causes()).isEqualTo(Map.of(TITLE, "unknown-round"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "#FFCFB5.(response).body.$.result[i].id", "#FFCFB5.(response).body.$.fields['k'].name" })
	void convertGivesTheCauseUnknownRoundWhenTheLoopOfTheLetterIsNotAroundTheReader(String old) {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), loopOver("1", "i", LIST),
				loopOverFields("1_0", "k", OBJECT), close("1_0_0"), notes("2", "{ \"title\": \"" + old + "\" }")));

		assertThat(converted.causes()).isEqualTo(Map.of(TITLE, "unknown-round"));
	}

	private static ObjectNode withAReaderInTheLoops(String title) {
		return withSteps(tickets(), method("1", "tickets.find").put("color", "#7A7A7A"), loopOver("2", "i", LIST),
				loopOverFields("2_0", "k", OBJECT), loopOverParts("2_0_0", "s", TEXT, ";"), notes("2_0_0_0", """
						{ "title": "%s", "key": "#FFCFB5.(response).body.$.fields['k']~",
						  "name": "#FFCFB5.(response).body.$.names[s]~" }""".formatted(title)));
	}

	/// The other 2 fields show that the converter reads the elements of the LOOPs.
	private static void assertThatOnlyTheTitleIsAStopScript(ConvertedTemplate converted) {
		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("key", "{#loop_2.item.$.key}")
			.containsEntry("name", "{#loop_3.item}");
		assertThat(converted.warningTuples()).containsExactly(tuple(READER, TITLE, "stop-script"));
	}

	private static String codeOf(ConvertedTemplate converted, String pointer) {
		assertThat(converted.scripts()).containsKey(pointer);
		return (String) converted.scripts().get(pointer).get("code");
	}

	private static ObjectNode tickets() {
		return method("0", "tickets.read").put("color", "#FFCFB5");
	}

	private static ObjectNode close(String index) {
		return method(index, "tickets.close").put("color", "#9EC798");
	}

	private static ObjectNode notes(String index, String fields) {
		return withFields(method(index, "notes.make"), fields);
	}

}
