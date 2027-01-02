package io.opencelium.core.workflow.legacy;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.WorkflowRequests;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.fieldBinding;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loop;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loopOver;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loopOverFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loopOverParts;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withEndpoint;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFieldBindings;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withHeader;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withVariables;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class WebhookReferenceTest {

	private static final String ALIAS = "tickets_make_1";

	private static final String NODE = "/draft/nodes/" + ALIAS;

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			${ticketId:string}      | text({#webhook.body.$.ticketId} orElse {#webhook.query.$.ticketId})
			${count:number}         | number({#webhook.body.$.count} orElse {#webhook.query.$.count})
			${count:integer}        | number({#webhook.body.$.count} orElse {#webhook.query.$.count})
			${open:boolean}         | boolean({#webhook.body.$.open} orElse {#webhook.query.$.open})
			${ids:array}            | {#webhook.body.$.ids} orElse {#webhook.query.$.ids}
			${ticket:object}        | {#webhook.body.$.ticket} orElse {#webhook.query.$.ticket}
			${ticketId}             | {#webhook.body.$.ticketId} orElse {#webhook.query.$.ticketId}
			${$ticket:string}       | text({#webhook.body.$['$ticket']} orElse {#webhook.query.$['$ticket']})
			${ticket.id:string}     | text({#webhook.body.$.ticket.id})
			${ticket.team.id}       | {#webhook.body.$.ticket.team.id}
			${ids[0]:number}        | number({#webhook.body.$.ids[0]})
			${tickets[1].id:string} | text({#webhook.body.$.tickets[1].id})
			""")
	void convertGivesTheExpressionWithTheFunctionOfTheTypeWhenTheFullValueIsAWebhookValue(String old,
			String expression) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(withFields(method("0", "tickets.make"), "{ \"id\": \"" + old + "\", \"count\": 5 }")));

		assertThat(converted.fieldsOfTheBody(ALIAS))
			.isEqualTo(Map.of("id", Map.of("$oc_expr", expression), "count", 5));
		assertThat(converted.stopScripts()).isEmpty();
		assertThat(converted.warnings()).isEmpty();
	}

	@Test
	void convertGivesTheExpressionInTheQueryTheHeaderAndTheBodyWhenTheOldRequestHasAWebhookValueThere() {
		ObjectNode method = withFields(withHeader(
				withEndpoint(method("0", "tickets.make"), "{url}/tickets?id=${ticketId:string}&state=open"),
				"{ \"X-Ticket\": \"${ticketId:string}\", \"Authorization\": \"${token}\" }"),
				"{ \"params\": { \"ids\": [ 5, \"${ticketId:number}\" ] } }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.node(ALIAS)).containsEntry("url", "{url}/tickets");
		assertThat(converted.requestOf(ALIAS)).isEqualTo(WorkflowRequests.fieldsOf("""
				{ "query": {
				    "id": { "$oc_expr": "text({#webhook.body.$.ticketId} orElse {#webhook.query.$.ticketId})" },
				    "state": "open" },
				  "header": {
				    "X-Ticket": { "$oc_expr": "text({#webhook.body.$.ticketId} orElse {#webhook.query.$.ticketId})" },
				    "Authorization": { "$oc_expr": "{#webhook.body.$.token} orElse {#webhook.query.$.token}" } },
				  "body": { "params": { "ids": [ 5,
				    { "$oc_expr": "number({#webhook.body.$.ticketId} orElse {#webhook.query.$.ticketId})" } ] } } }
				"""));
		assertThat(converted.stopScripts()).isEmpty();
	}

	@Test
	void convertGivesTheIndexOfTheLoopWhenTheWebhookValueHasItsLetter() {
		ObjectNode tickets = method("0", "tickets.read").put("color", "#FFCFB5");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets, loopOver("1", "i", "#FFCFB5.(response).body.$.result[]"),
					withFields(method("1_0", "tickets.make"), "{ \"id\": \"${tickets[i].id:string}\" }")));

		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("id",
				Map.of("$oc_expr", "text({#webhook.body.$.tickets[{#loop_1.index}].id})"));
		assertThat(converted.stopScripts()).isEmpty();
	}

	/// An expression is always the full value.
	@Test
	void convertGivesAStopScriptWhenAWebhookValueIsOnlyAPartOfTheText() {
		ObjectNode method = withFields(
				withEndpoint(method("0", "tickets.make"), "{url}/tickets/${ticketId:string}?id=${ticketId:string}"),
				"{ \"title\": \"Ticket ${ticketId:string}\" }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.stopScripts()).containsOnlyKeys(NODE + "/url", NODE + "/request/body/title");
		assertThat(converted.warningTuples()).containsExactlyInAnyOrder(tuple(ALIAS, NODE + "/url", "stop-script"),
				tuple(ALIAS, NODE + "/request/body/title", "stop-script"));
		assertThat(converted.requestOf(ALIAS)).containsEntry("query", WorkflowRequests.fieldsOf("""
				{ "id": { "$oc_expr": "text({#webhook.body.$.ticketId} orElse {#webhook.query.$.ticketId})" } }"""));
		assertThat(converted.causes())
			.isEqualTo(Map.of(NODE + "/url", "other", NODE + "/request/body/title", "other"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "${}", "${:string}", "${ticket id:string}", "${ids[i]:string}", "${ticket.id~:string}" })
	void convertGivesAStopScriptWhenTheNameOfTheWebhookValueHasNoRule(String old) {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(withFields(method("0", "tickets.make"),
				"{ \"title\": \"" + old + "\", \"id\": \"${ticket.id}\" }")));

		assertThat(converted.stopScripts()).containsOnlyKeys(NODE + "/request/body/title");
		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("id",
				Map.of("$oc_expr", "{#webhook.body.$.ticket.id}"));
	}

	/// A path of a workflow has 500 characters or less, with its start `body.$`. So only a save refuses the shorter name.
	@ParameterizedTest(name = "{0} characters")
	@CsvSource({ "495, refused", "600, unknown-source" })
	void convertGivesAStopScriptWhenTheNameOfTheWebhookValueIsTooLong(int length, String cause) {
		String tooLong = "${" + "a".repeat(length) + ":string}";
		ObjectNode method = withFields(withEndpoint(method("0", "tickets.make"), "{url}/tickets?id=" + tooLong),
				"{ \"title\": \"" + tooLong + "\", \"ids\": [ \"" + tooLong + "\" ], \"id\": \"${ticket.id}\" }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.stopScripts()).containsOnlyKeys(NODE + "/request/query/id", NODE + "/request/body/title",
				NODE + "/request/body/ids/0");
		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("id",
				Map.of("$oc_expr", "{#webhook.body.$.ticket.id}"));
		assertThat(converted.causes()).isEqualTo(Map.of(NODE + "/request/query/id", cause,
				NODE + "/request/body/title", cause, NODE + "/request/body/ids/0", cause));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			${fields:object}        | entries({#webhook.body.$.fields} orElse {#webhook.query.$.fields})
			${fields}               | entries({#webhook.body.$.fields} orElse {#webhook.query.$.fields})
			${ticket.fields:object} | entries({#webhook.body.$.ticket.fields})
			${tickets[0].fields}    | entries({#webhook.body.$.tickets[0].fields})
			""")
	void convertGivesTheEntriesOfTheWebhookValueInTheItemsWhenTheOldLoopHasForin(String old, String items) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(loopOverFields("0", "k", old), method("0_0", "tickets.make")));

		assertThat(converted.node("loop_1")).containsEntry("items", items);
		assertThat(converted.scripts()).isEmpty();
		assertThat(converted.warnings()).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			${names:string}        | text({#webhook.body.$.names} orElse {#webhook.query.$.names})
			${names}               | {#webhook.body.$.names} orElse {#webhook.query.$.names}
			${ticket.names:string} | text({#webhook.body.$.ticket.names})
			""")
	void convertGivesAScriptWithTheWebhookValueAsItsInputInTheItemsWhenTheOldLoopHasSplitString(String old,
			String expression) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(loopOverParts("0", "s", old, ";"), method("0_0", "tickets.make")));

		assertThat(converted.warnings()).isEmpty();
		assertThat(converted.scripts()).containsOnlyKeys("/draft/nodes/loop_1/items");
		assertThat(converted.inputsOfTheItems("loop_1")).containsExactly(Map.of("$oc_expr", expression));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			forin ${fields:object}                 | ${fields[k]~:string}        | text({#loop_1.item.$.key})
			forin ${fields:object}                 | ${fields[k]~}               | {#loop_1.item.$.key}
			forin ${fields}                        | ${fields['k']~:string}      | text({#loop_1.item.$.key})
			forin ${fields:object}                 | ${fields['k']}              | {#loop_1.item.$.value}
			forin ${fields:object}                 | ${fields['k']:number}       | number({#loop_1.item.$.value})
			forin ${fields:object}                 | ${fields['k'].name:string}  | text({#loop_1.item.$.value.name})
			forin ${fields:object}                 | ${fields['k'].teams[0].id}  | {#loop_1.item.$.value.teams[0].id}
			forin ${ticket.fields:object}          | ${ticket.fields[k]~:string} | text({#loop_1.item.$.key})
			${names:string} SplitString ';'        | ${names[k]~:string}         | text({#loop_1.item})
			${names} SplitString ';'               | ${names[k]~}                | {#loop_1.item}
			${names:string} SplitString ';'        | ${names[k]~:integer}        | number({#loop_1.item})
			${ticket.names:string} SplitString ';' | ${ticket.names[k]~:string}  | text({#loop_1.item})
			""")
	void convertGivesTheElementOfTheLoopInTheQueryTheHeaderAndTheBodyWhenTheOldReferenceReadsIt(String expression,
			String old, String element) {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(loopWith(expression), withFields(
				withHeader(withEndpoint(method("0_0", "tickets.make"), "{url}/tickets?id=" + old),
						"{ \"X-Ticket\": \"" + old + "\" }"),
				"{ \"title\": \"" + old + "\" }")));

		Map<String, Object> value = Map.of("$oc_expr", element);
		assertThat(converted.requestOf(ALIAS)).isEqualTo(
				Map.of("query", Map.of("id", value), "header", Map.of("X-Ticket", value), "body", Map.of("title", value)));
		assertThat(converted.warnings()).isEmpty();
	}

	/// `k` is the letter of the LOOP with `forin`, `s` that of the LOOP with `SplitString`, and `i` that of the LOOP with
	/// `for`.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			the name in another object       | ${others[k]~:string}
			the value in another object      | ${others['k']}
			the value without quotes         | ${fields[k]}
			the object of a response         | #FFCFB5.(response).body.$.fields['k']
			a part of another text           | ${others[s]~:string}
			the name in a text               | ${names['s']~:string}
			the value in a text              | ${names['s']}
			a part without its mark          | ${names[s]:string}
			the text of a response           | #FFCFB5.(response).body.$.names[s]~
			a part of a list                 | ${ids[i]~:string}
			the value in a list              | ${ids['i']}
			the name with an unknown letter  | ${fields[x]~:string}
			""")
	void convertGivesAStopScriptWhenTheWebhookValueDoesNotFitTheLoopOfItsLetter(String rule, String old) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "tickets.read").put("color", "#FFCFB5"), loopOver("1", "i", "${ids:array}"),
					loopOverFields("1_0", "k", "${fields:object}"), loopOverParts("1_0_0", "s", "${names:string}", ";"),
					withFields(method("1_0_0_0", "tickets.make"), """
							{ "title": "%s", "key": "${fields[k]~}", "name": "${names[s]~}" }""".formatted(old))));

		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("key", Map.of("$oc_expr", "{#loop_2.item.$.key}"))
			.containsEntry("name", Map.of("$oc_expr", "{#loop_3.item}"));
		assertThat(converted.warningTuples())
			.containsExactly(tuple(ALIAS, NODE + "/request/body/title", "stop-script"));
	}

	@Test
	void convertGivesTheWebhookValueAsTheInputOfTheScriptWhenAVariableOfTheOldCodeIsTheElementOfALoop() {
		ObjectNode file = withSteps(loopOverFields("0", "k", "${fields:object}"),
				loopOverParts("0_0", "s", "${names:string}", ";"),
				withFields(method("0_0_0", "tickets.make"), "{ \"title\": \"New\" }").put("color", "#9EC798"));

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(file,
				withVariables(fieldBinding("#9EC798", "body.$.title", "RESULT_VAR = VAR_0 + VAR_1;"), """
						//var VAR_0 = ${fields[k]~:string};
						//var VAR_1 = ${names[s]~};""")));

		assertThat(converted.scripts().get(NODE + "/request/body/title")).containsEntry("inputs", Map.of("VAR_0",
				Map.of("$oc_expr", "text({#loop_1.item.$.key})"), "VAR_1", Map.of("$oc_expr", "{#loop_2.item}")));
		assertThat(converted.warnings()).isEmpty();
	}

	private static ObjectNode loopWith(String expression) {
		return loop("0").put("iterator", "k").put("expression", expression);
	}

}
