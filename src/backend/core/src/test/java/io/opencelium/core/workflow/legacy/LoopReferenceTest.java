package io.opencelium.core.workflow.legacy;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loop;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loopOver;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withEndpoint;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// `#FFCFB5` is the color of `tickets_read_1`, which gives the lists, and `#9EC798` that of `tickets_close_1`.
class LoopReferenceTest {

	private static final String LIST = "#FFCFB5.(response).body.$.result[]";

	private static final String READER = "notes_make_1";

	private static final String TITLE = "/draft/nodes/" + READER + "/request/body/title";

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
	/// name, and it refuses the full file, because it names no place for a stop script in a LOOP.
	@ParameterizedTest(name = "{0} characters")
	@ValueSource(ints = { 495, 600 })
	void convertGivesAStopScriptOnlyInTheItemsWithTheLongNameWhenLoopsGoThroughWebhookValues(int length) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(loopOver("0", "i", "${ids:array}"), notes("0_0", "{ \"title\": \"New\" }"),
					loopOver("1", "i", "${" + "a".repeat(length) + ":array}"), notes("1_0", "{ \"title\": \"New\" }")));

		assertThat(converted.node("loop_1")).containsEntry("items",
				"{#webhook.body.$.ids} orElse {#webhook.query.$.ids}");
		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/loop_2/items");
		assertThat(converted.warningTuples())
			.containsExactly(tuple("loop_2", "/draft/nodes/loop_2/items", "stop-script"));
	}

	@Test
	void convertPermitsAMissingListWhenTheMethodOfTheListIsInAnIfBeforeTheLoop() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(condition("0"),
				method("0_0", "tickets.read").put("color", "#FFCFB5"), loopOver("1", "i", LIST),
				notes("1_0", "{ \"title\": \"New\" }")));

		assertThat(converted.node("loop_1")).containsEntry("items", "{#tickets_read_1.rs.body.$.result[*]?}");
	}

	/// A save refuses some of these references, and no stop script can stand before a LOOP.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "for #00AA11.(response).body.$.result[]", "for #FFCFB5.(response).fail.result[]",
			"for #7A7A7A.(response).body.$.result[]", "for #9EC798.(response).body.$.result[]",
			"for #FFCFB5.(response).body.$.result[k].items[]", "for #FFCFB5.(response).body.$.result[] or more",
			"for 5", "for ${ids:string}", "for ${ids:number}", "for ${ids:integer}", "for ${ids:boolean}",
			"for ${ids:array} or more", "for ${}", "forin #FFCFB5.(response).body.$.result",
			"#FFCFB5.(response).body.$.names SplitString ';'" })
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
		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/if_1/condition");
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
	@ValueSource(strings = { "forin #FFCFB5.(response).body.$.fields", "#FFCFB5.(response).body.$.names SplitString ';'" })
	void convertGivesAStopScriptWhenTheOuterLoopWithTheLetterIsNotOneWithFor(String expression) {
		ObjectNode reader = notes("1_0_0_0", """
				{ "title": "#FFCFB5.(response).body.$.result[i].id", "id": "#FFCFB5.(response).body.$.result[m].id" }""");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), loop("1").put("iterator", "i").put("expression", expression),
					loopOver("1_0", "i", LIST), loopOver("1_0_0", "m", LIST), reader));

		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/loop_1/items", TITLE);
		assertThat(converted.fieldsOfTheBody(READER)).containsEntry("id",
				"{#tickets_read_1.rs.body.$.result[{#loop_3.index}].id}");
	}

	/// The last 2 references read the element of a `forin` LOOP. As the name `i`, they would read another field.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			an unknown letter                     | #FFCFB5.(response).body.$.result[x].id
			the letter of a finished LOOP         | #FFCFB5.(response).body.$.result[i].id
			the letter of a LOOP with forin       | #FFCFB5.(response).body.$.result[k].id
			the letter of a LOOP with SplitString | #FFCFB5.(response).body.$.result[s].id
			the letter in quotes                  | #FFCFB5.(response).body.$.fields['k']
			the letter in quotes, for the name    | #FFCFB5.(response).body.$.fields['k']~
			""")
	void convertGivesAStopScriptWhenTheLetterIsNotOfALoopWithForAroundTheReader(String rule, String old) {
		ObjectNode reader = notes("2_0_0_0",
				"{ \"title\": \"" + old + "\", \"id\": \"#FFCFB5.(response).body.$.result[m].id\" }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), loopOver("1", "i", LIST),
				loop("2").put("iterator", "k").put("expression", "forin #FFCFB5.(response).body.$.fields"),
				loop("2_0").put("iterator", "s").put("expression", "#FFCFB5.(response).body.$.names SplitString ';'"),
				loopOver("2_0_0", "m", LIST), reader));

		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/loop_2/items",
				"/draft/nodes/loop_3/items", TITLE);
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
		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/if_1/condition");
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
