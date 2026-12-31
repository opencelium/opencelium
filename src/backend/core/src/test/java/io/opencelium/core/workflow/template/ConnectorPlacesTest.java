package io.opencelium.core.workflow.template;

import java.util.Map;

import org.junit.jupiter.api.Test;

import io.opencelium.core.testsupport.WorkflowRequests;

import static org.assertj.core.api.Assertions.assertThat;

class ConnectorPlacesTest {

	/// The nodes are not in the sequence of the order, and each connector has the name of its node.
	private static final String IN_EACH_BLOCK = """
			{ "nodes": {
			    "last": { "type": "operation", "connector": "of-last" },
			    "inBranch2": { "type": "operation", "connector": "of-inBranch2" },
			    "inBranch1": { "type": "operation", "connector": "of-inBranch1" },
			    "inElse": { "type": "operation", "connector": "of-inElse" },
			    "inThen": { "type": "operation", "connector": "of-inThen" },
			    "first": { "type": "operation", "connector": "of-first" },
			    "loop_1": { "type": "loop" }, "if_1": { "type": "if" }, "parallel_1": { "type": "parallel" } },
			  "order": [
			    { "alias": "first" },
			    { "alias": "loop_1", "body": [
			      { "alias": "if_1", "then": [ { "alias": "inThen" } ], "else": [ { "alias": "inElse" } ] },
			      { "alias": "parallel_1", "branches": [ [ { "alias": "inBranch1" } ], [ { "alias": "inBranch2" } ] ] }
			    ] },
			    { "alias": "last" } ] }
			""";

	private static final String THREE_CONNECTORS = """
			{ "nodes": {
			    "getTickets_1": { "type": "operation", "connector": "6f1c2a" },
			    "createCI_1": { "type": "operation", "connector": "8b20d4" },
			    "closeTicket_1": { "type": "operation", "connector": "6f1c2a" },
			    "sendReport_1": { "type": "operation", "connector": "9b3e07" } },
			  "order": [ { "alias": "getTickets_1" }, { "alias": "createCI_1" }, { "alias": "closeTicket_1" },
			             { "alias": "sendReport_1" } ] }
			""";

	@Test
	void ofGivesTheNumbersInTheSequenceOfTheOrderWhenTheNodesAreInEachBlock() {
		assertThat(namesIn(IN_EACH_BLOCK, Map.of())).isEqualTo(Map.of("of-first", "connector_1", "of-inThen",
				"connector_2", "of-inElse", "connector_3", "of-inBranch1", "connector_4", "of-inBranch2", "connector_5",
				"of-last", "connector_6"));
	}

	@Test
	void ofGives1PlaceToAConnectorWhen2NodesHaveIt() {
		assertThat(namesIn(THREE_CONNECTORS, Map.of()))
			.isEqualTo(Map.of("6f1c2a", "connector_1", "8b20d4", "connector_2", "9b3e07", "connector_3"));
	}

	@Test
	void ofKeepsTheGivenNameAndNumbersOnlyTheOthersWhenAConnectorHasAName() {
		assertThat(namesIn(THREE_CONNECTORS, Map.of("6f1c2a", "ticketSystem")))
			.isEqualTo(Map.of("6f1c2a", "ticketSystem", "8b20d4", "connector_1", "9b3e07", "connector_2"));
	}

	@Test
	void ofGivesConnector2ToTheFirstConnectorWhenTheSecondOneHasTheNameConnector1() {
		assertThat(namesIn(THREE_CONNECTORS, Map.of("8b20d4", "connector_1")))
			.isEqualTo(Map.of("6f1c2a", "connector_2", "8b20d4", "connector_1", "9b3e07", "connector_3"));
	}

	@Test
	void ofGivesTheLowestFreeNumberWhenAGivenNameTakesANumberInTheMiddle() {
		assertThat(namesIn(THREE_CONNECTORS, Map.of("9b3e07", "connector_2")))
			.isEqualTo(Map.of("6f1c2a", "connector_1", "8b20d4", "connector_3", "9b3e07", "connector_2"));
	}

	@Test
	void ofGivesNoPlaceWhenNoNodeHasAConnector() {
		assertThat(namesIn("""
				{ "nodes": { "request_1": { "type": "request", "request": { "body": { "connector": "USB-C" } } } },
				  "order": [ { "alias": "request_1" } ] }
				""", Map.of())).isEmpty();
	}

	/// A field `connector` in the body of a request is a value for the external system.
	@Test
	void replaceKeysInChangesOnlyTheConnectorOfEachOperationWhenOtherValuesHaveTheSameFieldName() {
		String draft = """
				{ "nodes": {
				    "getTickets_1": { "type": "operation", "name": "Get tickets", "connector": "%1$s", "method": "GET",
				      "url": "{url}/tickets", "request": { "query": { "limit": 1.50, "state": null } } },
				    "createCI_1": { "type": "operation", "connector": "%2$s", "method": "POST", "url": "{url}/objects",
				      "request": { "body": { "connector": "USB-C", "cables": [ { "connector": "HDMI" } ] } } },
				    "closeTicket_1": { "type": "operation", "connector": "%1$s", "method": "POST", "url": "{url}/closed" },
				    "request_1": { "type": "request", "method": "POST", "url": "https://chat.example.com/messages",
				      "request": { "body": { "connector": "USB-A" } } } },
				  "order": [ { "alias": "getTickets_1" }, { "alias": "createCI_1" }, { "alias": "closeTicket_1" },
				             { "alias": "request_1" } ],
				  "layout": { "getTickets_1": { "x": 80, "y": 120 } } }
				""";
		Map<String, Object> ofTheWorkflow = WorkflowRequests.fieldsOf(draft.formatted("6f1c2a", "8b20d4"));
		ConnectorPlaces places = new ConnectorPlaces(Map.of("6f1c2a", "ticketSystem", "8b20d4", "connector_1"));

		Map<String, Object> ofTheTemplate = places.replaceKeysIn(ofTheWorkflow);

		assertThat(ofTheTemplate).isEqualTo(WorkflowRequests.fieldsOf(draft.formatted("ticketSystem", "connector_1")));
		assertThat(ofTheWorkflow).as("the draft of the workflow")
			.isEqualTo(WorkflowRequests.fieldsOf(draft.formatted("6f1c2a", "8b20d4")));
	}

	private static Map<String, String> namesIn(String draft, Map<String, String> givenNames) {
		return ConnectorPlaces.of(WorkflowRequests.fieldsOf(draft), givenNames).namesByConnectorKey();
	}

}
