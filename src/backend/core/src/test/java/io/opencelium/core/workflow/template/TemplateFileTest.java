package io.opencelium.core.workflow.template;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.opencelium.core.testsupport.WorkflowRequests;

import static org.assertj.core.api.Assertions.assertThat;

class TemplateFileTest {

	private static final String DRAFT = """
			{ "nodes": { "getTickets_1": { "type": "operation", "connector": "ticketSystem", "method": "GET",
			    "url": "{url}/tickets", "request": { "query": { "limit": 1.50, "state": null } } } },
			  "order": [ { "alias": "getTickets_1" } ],
			  "layout": { "getTickets_1": { "x": 80, "y": 120 } } }
			""";

	@Test
	void toFieldsGivesFormat1WithTheTextsThePlacesAndTheDraftWhenAPlaceHasNoInvokerName() {
		Map<String, String> invokersByPlace = new LinkedHashMap<>();
		invokersByPlace.put("ticketSystem", "Jira");
		invokersByPlace.put("connector_1", null);
		TemplateFile file = new TemplateFile("Tickets to CMDB", "Makes a CI for each open ticket.",
				new TemplateContent(invokersByPlace, WorkflowRequests.fieldsOf(DRAFT)));

		assertThat(file.toFields()).isEqualTo(WorkflowRequests.fieldsOf("""
				{ "format": 1, "name": "Tickets to CMDB", "description": "Makes a CI for each open ticket.",
				  "connectors": { "ticketSystem": { "invoker": "Jira" }, "connector_1": { "invoker": null } },
				  "draft": DRAFT }
				""".replace("DRAFT", DRAFT)));
	}

	@Test
	void toFieldsKeepsTheFieldsWithNullAndWithoutAPlaceWhenTheWorkflowTemplateHasNeither() {
		TemplateFile file = new TemplateFile("Tickets to CMDB", null,
				new TemplateContent(Map.of(), WorkflowRequests.fieldsOf(DRAFT)));

		assertThat(file.toFields()).containsOnlyKeys("format", "name", "description", "connectors", "draft")
			.containsEntry("description", null)
			.containsEntry("connectors", Map.of());
	}

	@Test
	void toStringShowsNoTextOfTheFileWhenALogLineShowsIt() {
		TemplateFile file = new TemplateFile("Tickets to CMDB", "For the team in Berlin.",
				new TemplateContent(Map.of("ticketSystem", "Jira"), WorkflowRequests.fieldsOf(DRAFT)));

		assertThat(file.toString()).doesNotContain("Tickets to CMDB", "Berlin", "ticketSystem", "Jira", "getTickets_1");
	}

}
