package io.opencelium.core.workflow.rules;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

class NodeSplitRulesTest {

	private static final String ALIAS = "createTickets_1";

	private static final String FIELD = "/draft/nodes/createTickets_1/split";

	private static final String CORRECT = "{ \"list\": \"$.tickets\", \"maxItems\": 100 }";

	private static final String TICKETS = "\"{#webhook.body.$.tickets}\"";

	private static final String BODY = "{ \"source\": \"nightly\", \"tickets\": " + TICKETS + " }";

	@ParameterizedTest(name = "{1} in the node type {0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			operation | { "list": "$.tickets" }
			operation | { "list": "$.tickets", "maxItems": 1 }
			operation | { "list": "$.tickets", "maxItems": 100000, "whenEmpty": "skip" }
			request   | { "list": "$.tickets" }
			request   | { "list": "$.tickets", "maxItems": 1, "whenEmpty": "send" }
			request   | { "list": "$.tickets", "maxItems": 100000 }
			operation | { "list": "$.tickets", "maxBytes": 1000 }
			operation | { "list": "$.tickets", "maxBytes": 100000000, "onError": "stop" }
			request   | { "list": "$.tickets", "maxBytes": 1000, "onError": "continue" }
			request   | { "list": "$.tickets", "maxItems": 100, "maxBytes": 100000000, "onError": "stop", "whenEmpty": "skip" }
			""")
	void examineGivesNoErrorWhenANodeWithARequestHasASplit(String type, String split) {
		assertThat(errorsOf(aNode(type, split, BODY))).isEmpty();
	}

	/// `LIST` is a reference to a list.
	@ParameterizedTest(name = "{0} in {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			$                  | LIST
			$.data.tickets     | { "data": { "tickets": LIST } }
			$.tickets[1].notes | { "tickets": [ { "id": 7 }, { "notes": LIST } ] }
			$.tickets[-1].notes | { "tickets": [ { "id": 7 }, { "notes": LIST } ] }
			$[0]               | [ LIST, 5 ]
			$['all.tickets']   | { "all.tickets": LIST }
			""")
	void examineGivesNoErrorWhenTheListNamesAPlaceInTheBody(String list, String body) {
		assertThat(errorsOf(aNode("request", splitAt(list), body.replace("LIST", TICKETS)))).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"{#webhook.body.$.tickets?}\"", "\"{#webhook.body.$.tickets[*]}\"",
			"{ \"$oc_expr\": \"{#webhook.body.$.tickets}\" }", "{ \"$oc_script\": { \"code\": \"return [ 1, 2 ];\" } }" })
	void examineGivesNoErrorWhenAValueOfTheRunGivesTheList(String value) {
		assertThat(errorsOf(aNode("operation", CORRECT, "{ \"tickets\": " + value + " }"))).isEmpty();
	}

	/// Only the run refuses these values.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"all\"", "7", "{ \"id\": 7 }" })
	void examineGivesNoErrorWhenALiteralTextOrNumberOrObjectIsAtTheList(String literal) {
		assertThat(errorsOf(aNode("request", CORRECT, "{ \"tickets\": " + literal + " }"))).isEmpty();
	}

	/// 4294967298 is 2 when a reader keeps only its lower 32 bits.
	@ParameterizedTest(name = "{1} elements in the node type {0}")
	@CsvSource({ "operation, 0", "operation, 100001", "operation, -100", "operation, 4294967298", "request, 0",
			"request, 100001" })
	void examineGivesOutsideLimitsWhenTheNumberOfElementsIsOutsideItsLimits(String type, String maxItems) {
		assertThat(errorsOf(aNode(type, splitWith("\"maxItems\": " + maxItems), BODY)))
			.containsExactly(new Found(ALIAS, FIELD + "/maxItems", "outside-limits"));
	}

	/// 4294968296 is 1000 when a reader keeps only its lower 32 bits.
	@ParameterizedTest(name = "{1} bytes in the node type {0}")
	@CsvSource({ "operation, 999", "operation, 100000001", "operation, 0", "operation, -1000", "operation, 4294968296",
			"request, 999", "request, 100000001" })
	void examineGivesOutsideLimitsWhenTheNumberOfBytesIsOutsideItsLimits(String type, String maxBytes) {
		assertThat(errorsOf(aNode(type, splitWith("\"maxBytes\": " + maxBytes), BODY)))
			.containsExactly(new Found(ALIAS, FIELD + "/maxBytes", "outside-limits"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "true", "1000.5", "\"1000\"", "[ 1000 ]", "\"{#global.size}\"",
			"{ \"$oc_expr\": \"1000\" }" })
	void examineGivesWrongTypeWhenTheNumberOfBytesIsNoWholeNumber(String maxBytes) {
		assertThat(errorsOf(aNode("operation", splitWith("\"maxBytes\": " + maxBytes), BODY)))
			.containsExactly(new Found(ALIAS, FIELD + "/maxBytes", "wrong-type"));
	}

	/// `skip` and `send` are the values of `whenEmpty`.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			"Continue"          | invalid-value
			"stop "             | invalid-value
			"skip"              | invalid-value
			"send"              | invalid-value
			""                  | invalid-value
			"{#global.onError}" | invalid-value
			null                | wrong-type
			true                | wrong-type
			[ "stop" ]          | wrong-type
			""")
	void examineGivesTheErrorOfTheFieldWhenOnErrorIsNotStopOrContinue(String onError, String code) {
		assertThat(errorsOf(aNode("request", splitWith("\"onError\": " + onError), BODY)))
			.containsExactly(new Found(ALIAS, FIELD + "/onError", code));
	}

	/// A run reads no reference and no expression in these fields.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "true", "2.5", "\"100\"", "[ 100 ]", "\"{#global.size}\"",
			"{ \"$oc_expr\": \"100\" }" })
	void examineGivesWrongTypeWhenTheNumberOfElementsIsNoWholeNumber(String maxItems) {
		assertThat(errorsOf(aNode("operation", splitWith("\"maxItems\": " + maxItems), BODY)))
			.containsExactly(new Found(ALIAS, FIELD + "/maxItems", "wrong-type"));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			"Skip"            | invalid-value
			"send "           | invalid-value
			""                | invalid-value
			"{#global.empty}" | invalid-value
			null              | wrong-type
			true              | wrong-type
			[ "send" ]        | wrong-type
			""")
	void examineGivesTheErrorOfTheFieldWhenWhenEmptyIsNotSkipOrSend(String whenEmpty, String code) {
		assertThat(errorsOf(aNode("request", splitWith("\"whenEmpty\": " + whenEmpty), BODY)))
			.containsExactly(new Found(ALIAS, FIELD + "/whenEmpty", code));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "100", "\"$.tickets\"", "[ \"$.tickets\" ]" })
	void examineGivesWrongTypeWhenTheSplitIsNoObject(String split) {
		assertThat(errorsOf(aNode("request", split, BODY))).containsExactly(new Found(ALIAS, FIELD, "wrong-type"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{}", "{ \"maxItems\": 100, \"whenEmpty\": \"send\" }" })
	void examineGivesMissingFieldWhenTheSplitHasNoList(String split) {
		assertThat(errorsOf(aNode("operation", split, BODY)))
			.containsExactly(new Found(ALIAS, FIELD + "/list", "missing-field"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "5", "[ \"$.tickets\" ]", "{ \"$oc_expr\": \"'$.tickets'\" }" })
	void examineGivesWrongTypeWhenTheListIsNoText(String list) {
		assertThat(errorsOf(aNode("operation", "{ \"list\": " + list + " }", BODY)))
			.containsExactly(new Found(ALIAS, FIELD + "/list", "wrong-type"));
	}

	/// Each path can name more than 1 place, or no place, whatever the body holds.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "tickets", "body.$.tickets", "$.", "$.tickets[*]", "$..tickets", "$.tickets[?(@.id == 1)]",
			"$.tickets[0:2]", "$.tickets[0,1]", "$['source','tickets']", "$.tickets.length()", "{#global.place}" })
	void examineGivesInvalidValueWhenTheListIsNoDefinitePath(String list) {
		assertThat(errorsOf(aNode("request", splitAt(list), BODY)))
			.containsExactly(new Found(ALIAS, FIELD + "/list", "invalid-value"));
	}

	@ParameterizedTest(name = "{0} in {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			$.other              | { "tickets": LIST }
			$.Tickets            | { "tickets": LIST }
			$.data.tickets       | { "data": { "id": 7 }, "tickets": LIST }
			$.tickets[1].notes   | { "tickets": [ { "notes": LIST } ] }
			$.tickets[-3].notes  | { "tickets": [ { "id": 7 }, { "notes": LIST } ] }
			$.tickets.items      | { "tickets": LIST }
			$.tickets[0]         | { "tickets": LIST }
			$.tickets            | LIST
			$.tickets.items      | { "tickets": { "$oc_expr": "{#webhook.body.$.tickets}" } }
			$.tickets['$oc_expr'] | { "tickets": { "$oc_expr": "{#webhook.body.$.tickets}" } }
			""")
	void examineGivesSplitListPlaceWhenTheListNamesNoPlaceInTheBodyOrAPlaceInAValueOfTheRun(String list, String body) {
		assertThat(errorsOf(aNode("operation", splitAt(list), body.replace("LIST", TICKETS))))
			.containsExactly(new Found(ALIAS, FIELD + "/list", "split-list-place"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", ", \"request\": {}", ", \"request\": { \"query\": { \"tickets\": \"7\" } }",
			", \"request\": { \"body\": null }" })
	void examineGivesSplitListPlaceWhenTheNodeHasNoBody(String request) {
		assertThat(errorsOf(aNodeWith("request", "\"split\": " + CORRECT + request)))
			.containsExactly(new Found(ALIAS, FIELD + "/list", "split-list-place"));
	}

	@ParameterizedTest(name = "contentType {0} and the header {1}")
	@CsvSource(nullValues = "none", value = { "application/x-www-form-urlencoded, none", "text/plain, none",
			"none, application/x-www-form-urlencoded", "none, text/plain",
			"application/x-www-form-urlencoded, application/json" })
	void examineGivesSplitBodyFormatWhenTheFormatOfTheBodyIsNotJson(String contentType, String header) {
		assertThat(errorsOf(aNodeWithTheFormat(contentType, header)))
			.containsExactly(new Found(ALIAS, FIELD + "/list", "split-body-format"));
	}

	/// Only the run knows the format of a text with a reference.
	@ParameterizedTest(name = "contentType {0} and the header {1}")
	@CsvSource(nullValues = "none", value = { "application/json, none", "none, application/json; charset=utf-8",
			"application/json, text/plain", "{#global.format}, none", "none, {#global.format}" })
	void examineGivesNoErrorWhenTheFormatOfTheBodyIsJsonOrAValueOfTheRun(String contentType, String header) {
		assertThat(errorsOf(aNodeWithTheFormat(contentType, header))).isEmpty();
	}

	/// Without this error, the external system would get the description of 1 element and not the list.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[]", "[ { \"id\": \"{#webhook.body.$.tickets[*].id}\" } ]",
			"[ \"{#webhook.body.$.tickets[*]}\" ]", "[ 1, 2 ]",
			"[ \"{#webhook.body.$.tickets}\", \"{#webhook.body.$.tickets}\" ]" })
	void examineGivesSplitElementFormWhenAnArrayIsAtTheList(String array) {
		assertThat(errorsOf(aNode("request", CORRECT, "{ \"tickets\": " + array + " }")))
			.containsExactly(new Found(ALIAS, FIELD + "/list", "split-element-form"));
	}

	/// A run would ignore a field that the engine does not read, and the OpenCelium user would not see it.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			size     | 100
			maxbytes | 1000000
			onerror  | "stop"
			""")
	void examineGivesUnknownFieldWhenTheSplitHasAFieldThatTheEngineDoesNotRead(String field, String value) {
		assertThat(errorsOf(aNode("operation", splitWith("\"" + field + "\": " + value), BODY)))
			.containsExactly(new Found(ALIAS, FIELD + "/" + field, "unknown-field"));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			script_1   | { "type": "script", "split": { "list": "$.tickets" }, "code": "return 5;" }
			if_1       | { "type": "if", "split": { "list": "$.tickets" }, "condition": "1 == 1" }
			loop_1     | { "type": "loop", "split": { "list": "$.tickets" }, "items": "{#webhook.body.$.tickets[*]}" }
			parallel_1 | { "type": "parallel", "split": { "list": "$.tickets" } }
			""")
	void examineGivesUnknownFieldOnlyAtTheOtherNodeWhenANodeWithoutARequestHasASplit(String alias, String node) {
		Map<String, String> nodes = aNode("operation", CORRECT, BODY);
		nodes.put(alias, node);

		assertThat(errorsOf(nodes)).containsExactly(new Found(alias, "/draft/nodes/" + alias + "/split", "unknown-field"));
	}

	/// The first text of the reader has a reference to a node with 1 request.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#createTickets_1.rs.body.$.id}", "{#createTickets_1.rq.body.$.tickets}",
			"{#createTickets_1.rs.status?}", "Status {#createTickets_1.rs.header.$.X-Id}" })
	void examineGivesRoundSelectorCountOnlyForTheDividedNodeWhenAReferenceHasNoRequestSelector(String reference) {
		assertThat(errorsOf(withALaterNode(reference))).containsExactly(
				new Found("sendReport_1", "/draft/nodes/sendReport_1/request/body/1", "round-selector-count"));
	}

	@Test
	void examineGivesNoErrorWhenALaterNodeReadsFailedOfADividedNodeWithoutARequestSelector() {
		assertThat(errorsOf(withALaterNode("{#createTickets_1.failed}"))).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#createTickets_1[*].rs.body.$.id}", "{#createTickets_1[0].rs.status}",
			"{#createTickets_1[-1].rq.body.$.tickets}", "{#createTickets_1[*].failed}" })
	void examineGives1ErrorOnlyForTheDividedNodeWhenAReferenceHasARequestSelector(String reference) {
		assertThat(errorsOf(withALaterNode(reference))).extracting(Found::path)
			.containsExactly("/draft/nodes/sendReport_1/request/body/1");
	}

	private static Map<String, String> withALaterNode(String reference) {
		Map<String, String> nodes = aNode("request", CORRECT, BODY);
		nodes.put("createCI_1",
				"{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"https://cmdb.example.com/objects\" }");
		nodes.put("sendReport_1", """
				{ "type": "request", "method": "POST", "url": "https://mail.example.com/reports",
				  "request": { "body": [ "{#createCI_1.rs.body.$.id}", "%s" ] } }""".formatted(reference));
		return nodes;
	}

	private static String splitAt(String list) {
		return "{ \"list\": \"" + list + "\", \"maxItems\": 100 }";
	}

	private static String splitWith(String field) {
		return "{ \"list\": \"$.tickets\", " + field + " }";
	}

	/// The format is missing at a place with `null`.
	private static Map<String, String> aNodeWithTheFormat(String contentType, String header) {
		return aNodeWith("request", "\"split\": " + CORRECT + ", "
				+ (contentType == null ? "" : "\"contentType\": \"" + contentType + "\", ") + "\"request\": { "
				+ (header == null ? "" : "\"header\": { \"Content-Type\": \"" + header + "\" }, ") + "\"body\": " + BODY
				+ " }");
	}

	private static Map<String, String> aNode(String type, String split, String body) {
		return aNodeWith(type, "\"split\": " + split + ", \"request\": { \"body\": " + body + " }");
	}

	private static Map<String, String> aNodeWith(String type, String fields) {
		String connector = type.equals("operation") ? "\"connector\": \"6f1c2a\", " : "";
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put(ALIAS, "{ \"type\": \"" + type + "\", " + connector
				+ "\"method\": \"POST\", \"url\": \"https://tickets.example.com/tickets\", " + fields + " }");
		return nodes;
	}

	private static List<Found> errorsOf(Map<String, String> nodes) {
		WorkflowBody body = WorkflowBody.parse(WorkflowFixture.withNodes(nodes).toString().getBytes(UTF_8)).orElseThrow();
		return WorkflowRules.examine(body)
			.errors()
			.stream()
			.map(finding -> new Found(finding.alias(), finding.path(), finding.code().code()))
			.toList();
	}

	private record Found(String alias, String path, String code) {

	}

}
