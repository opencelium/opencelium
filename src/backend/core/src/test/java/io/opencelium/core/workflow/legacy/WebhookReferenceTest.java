package io.opencelium.core.workflow.legacy;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.WorkflowRequests;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loopOver;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withEndpoint;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withHeader;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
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
	@ValueSource(ints = { 495, 600 })
	void convertGivesAStopScriptWhenTheNameOfTheWebhookValueIsTooLong(int length) {
		String tooLong = "${" + "a".repeat(length) + ":string}";
		ObjectNode method = withFields(withEndpoint(method("0", "tickets.make"), "{url}/tickets?id=" + tooLong),
				"{ \"title\": \"" + tooLong + "\", \"ids\": [ \"" + tooLong + "\" ], \"id\": \"${ticket.id}\" }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.stopScripts()).containsOnlyKeys(NODE + "/request/query/id", NODE + "/request/body/title",
				NODE + "/request/body/ids/0");
		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("id",
				Map.of("$oc_expr", "{#webhook.body.$.ticket.id}"));
	}

}
