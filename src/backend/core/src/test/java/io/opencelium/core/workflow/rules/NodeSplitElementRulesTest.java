package io.opencelium.core.workflow.rules;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/// `TICKETS` in an entry is the start of a path to the tickets in the response of `getTickets_1`.
class NodeSplitElementRulesTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String ORDER = """
			[ { "alias": "getTickets_1" }, { "alias": "getUsers_1" },
			  { "alias": "loop_1", "body": [ { "alias": "createCI_1" }, { "alias": "closeCI_1" },
			                                 { "alias": "updateTickets_1" } ] },
			  { "alias": "createTickets_1" } ]""";

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			2 fields of 1 list                | { "id": "{#TICKETS[*].id}", "title": "{#TICKETS[*].title?}" }
			a single value                    | "{#TICKETS[*].title}"
			the full element                  | "{#TICKETS[*]}"
			1 filter                          | { "id": "{#TICKETS[?(@.state == 'open')].id}", "title": "{#TICKETS[?(@.state == 'open')].title}" }
			a filter with $ after the list    | { "id": "{#TICKETS[*].id}", "tag": "{#TICKETS[*].tags[?(@.id == $.main)].id}" }
			1 slice                           | { "id": "{#TICKETS[0:2].id}", "title": "{#TICKETS[0:2].title}" }
			a second list                     | { "id": "{#TICKETS[*].id}", "tags": "{#TICKETS[*].tags[*]}" }
			references without a source list  | { "id": "{#TICKETS[*].id}", "team": "{#global.team}", "status": "{#getTickets_1.rs.status}", "kind": "new" }
			an expression                     | { "text": { "$oc_expr": "concat({#TICKETS[*].id}, {#TICKETS[*].title})" } }
			the inputs of a script            | { "id": "{#TICKETS[*].id}", "x": { "$oc_script": { "code": "return 5;", "inputs": { "title": "{#TICKETS[*].title}" } } } }
			an array in the element form      | { "rows": [ "{#TICKETS[*].id}", { "title": "{#TICKETS[*].title}" } ] }
			2 nodes of 1 LOOP                 | { "id": "{#createCI_1[*].rs.body.$.id}", "closed": "{#closeCI_1[*].rs.status}" }
			the start data                    | { "id": "{#webhook.body.$.tickets[*].id}", "title": "{#webhook.body.$.tickets[*].title}" }
			""")
	void examineGivesNoErrorWhenTheReferencesOfTheElementFormHave1SourceList(String form, String entry) {
		assertThat(errorsOf("createTickets_1", entry)).isEmpty();
	}

	/// The condition of an if node and the list of a LOOP are expressions, but a field of an element is not.
	@Test
	void examineGivesNoErrorWhenAFieldOfTheElementFormHasTheNameOfAnExpressionField() {
		String entry = "{ \"items\": \"{#TICKETS[*].id}\", \"condition\": \"{#TICKETS[*].title}\" }";

		assertThat(errorsOf("createTickets_1", entry)).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			the lists of 2 nodes              | { "id": "{#TICKETS[*].id}", "user": "{#getUsers_1.rs.body.$.result[*].id}" }
			2 lists of 1 response             | { "id": "{#TICKETS[*].id}", "user": "{#getTickets_1.rs.body.$.users[*].id}" }
			a filter and the full list        | { "id": "{#TICKETS[?(@.state == 'open')].id}", "title": "{#TICKETS[*].title}" }
			2 slices                          | { "id": "{#TICKETS[0:2].id}", "title": "{#TICKETS[1:3].title}" }
			the rounds and the list           | { "id": "{#createCI_1[*].rs.body.$.id}", "title": "{#TICKETS[*].title}" }
			2 lists in 1 text                 | "{#TICKETS[*].id}: {#getUsers_1.rs.body.$.result[*].name}"
			2 lists in 1 expression           | { "$oc_expr": "concat({#TICKETS[*].id}, {#getUsers_1.rs.body.$.result[*].name})" }
			another list in a script          | { "id": "{#TICKETS[*].id}", "x": { "$oc_script": { "code": "return 5;", "inputs": { "users": "{#getUsers_1.rs.body.$.result[*]}" } } } }
			another list in an array          | { "id": "{#TICKETS[*].id}", "rows": [ 7, "{#getUsers_1.rs.body.$.result[*].id}" ] }
			a third field with another list   | { "id": "{#TICKETS[*].id}", "title": "{#TICKETS[*].title}", "user": "{#getUsers_1.rs.body.$.result[*].id}" }
			""")
	void examineGivesSplitSourceListWhenTheReferencesOfTheElementFormHaveDifferentSourceLists(String form,
			String entry) {
		assertThat(errorsOf("createTickets_1", entry)).containsExactly(sourceListErrorOf("createTickets_1"));
	}

	/// A run would not know how many elements the list has.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"id\": \"{#getTickets_1.rs.body.$.id}\" }", "\"{#TICKETS}\"", "\"{#TICKETS[0].id}\"",
			"{ \"id\": \"{#createCI_1[0].rs.body.$.id}\" }", "{ \"team\": \"{#global.team}\", \"kind\": \"new\" }",
			"{ \"kind\": \"new\" }", "{}", "5", "\"new\"", "null",
			"{ \"$oc_expr\": \"'{#TICKETS[*].id}'\" }" })
	void examineGivesSplitSourceListWhenNoReferenceOfTheElementFormHasASourceList(String entry) {
		assertThat(errorsOf("createTickets_1", entry)).containsExactly(sourceListErrorOf("createTickets_1"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"id\": \"{#loop_1.item.$.tags[*].id}\", \"name\": \"{#loop_1.item.$.tags[*].name}\" }",
			"{ \"id\": \"{#createCI_1.rs.body.$.ports[*].id}\", \"ticket\": \"{#loop_1.item.$.id}\" }" })
	void examineGivesNoErrorWhenTheDividedNodeReadsAListInItsOwnRound(String entry) {
		assertThat(errorsOf("updateTickets_1", entry)).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"id\": \"{#loop_1.item.$.id}\", \"number\": \"{#loop_1.index}\" }",
			"{ \"id\": \"{#loop_1.item.$.tags[*].id}\", \"port\": \"{#createCI_1.rs.body.$.ports[*].id}\" }" })
	void examineGivesSplitSourceListWhenTheDividedNodeReadsNoOr2ListsInItsOwnRound(String entry) {
		assertThat(errorsOf("updateTickets_1", entry)).containsExactly(sourceListErrorOf("updateTickets_1"));
	}

	private static Found sourceListErrorOf(String alias) {
		return new Found(alias, "/draft/nodes/" + alias + "/split/list", "split-source-list");
	}

	private static List<Found> errorsOf(String alias, String entry) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", aRequest(""));
		nodes.put("getUsers_1", aRequest(""));
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#getTickets_1.rs.body.$.result[*]}\" }");
		nodes.put("createCI_1", aRequest(""));
		nodes.put("closeCI_1", aRequest(""));
		nodes.put("updateTickets_1", aRequest(""));
		nodes.put("createTickets_1", aRequest(""));
		nodes.put(alias, aRequest(", \"split\": { \"list\": \"$.tickets\", \"maxItems\": 100 }, "
				+ "\"request\": { \"body\": { \"tickets\": [ "
				+ entry.replace("TICKETS", "getTickets_1.rs.body.$.result") + " ] } }"));
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);
		((ObjectNode) workflow.get("draft")).set("order", JSON.readTree(ORDER));
		return WorkflowRules.examine(WorkflowBody.parse(workflow.toString().getBytes(UTF_8)).orElseThrow())
			.errors()
			.stream()
			.map(finding -> new Found(finding.alias(), finding.path(), finding.code().code()))
			.toList();
	}

	private static String aRequest(String fields) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"https://tickets.example.com/tickets\"" + fields
				+ " }";
	}

	private record Found(String alias, String path, String code) {

	}

}
