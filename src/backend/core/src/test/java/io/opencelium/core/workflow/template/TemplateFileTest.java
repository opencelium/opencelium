package io.opencelium.core.workflow.template;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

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
	void ofGivesTheTextsThePlacesInTheirOrderAndTheDraftWhenTheBodyIsATemplateFile() {
		TemplateFile file = TemplateFile.of(body("""
				{ "format": 1, "name": "Tickets to CMDB", "description": "Makes a CI for each open ticket.",
				  "connectors": { "ticketSystem": { "invoker": "Jira" }, "connector_1": { "invoker": null } },
				  "draft": DRAFT }
				"""));

		assertThat(file.name()).as("the name").isEqualTo("Tickets to CMDB");
		assertThat(file.description()).as("the description").isEqualTo("Makes a CI for each open ticket.");
		assertThat(file.content().invokersByPlace()).as("the invoker names")
			.containsExactly(entry("ticketSystem", "Jira"), entry("connector_1", null));
		assertThat(file.content().draft()).as("the draft").isEqualTo(WorkflowRequests.fieldsOf(DRAFT));
	}

	@Test
	void ofGivesNoDescriptionWhenTheBodyHasNoneOrNull() {
		TemplateFile withoutTheField = TemplateFile
			.of(body("{ \"format\": 1, \"name\": \"Tickets\", \"connectors\": {}, \"draft\": DRAFT }"));
		TemplateFile withNull = TemplateFile.of(body(
				"{ \"format\": 1, \"name\": \"Tickets\", \"description\": null, \"connectors\": {}, \"draft\": DRAFT }"));

		assertThat(withoutTheField.description()).as("the description without the field").isNull();
		assertThat(withNull.description()).as("the description with null").isNull();
		assertThat(withoutTheField.content().invokersByPlace()).as("the invoker names").isEmpty();
	}

	@Test
	void toFieldsGivesTheFieldsOfTheBodyWhenTheFileComesFromABody() {
		WorkflowBody body = body("""
				{ "format": 1, "name": "Tickets to CMDB", "description": null,
				  "connectors": { "ticketSystem": { "invoker": "Jira" }, "connector_1": { "invoker": null } },
				  "draft": DRAFT }
				""");

		assertThat(TemplateFile.of(body).toFields()).isEqualTo(body.fields());
	}

	@Test
	void toStringShowsNoTextOfTheFileWhenALogLineShowsIt() {
		TemplateFile file = new TemplateFile("Tickets to CMDB", "For the team in Berlin.",
				new TemplateContent(Map.of("ticketSystem", "Jira"), WorkflowRequests.fieldsOf(DRAFT)));

		assertThat(file.toString()).doesNotContain("Tickets to CMDB", "Berlin", "ticketSystem", "Jira", "getTickets_1");
	}

	private static WorkflowBody body(String json) {
		return WorkflowBody.parse(json.replace("DRAFT", DRAFT).getBytes(StandardCharsets.UTF_8)).orElseThrow();
	}

}
