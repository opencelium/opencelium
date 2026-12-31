package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowTemplateUseIntegrationTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowTemplateUseIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void useGivesCreatedWithTheConnectorOfThePlaceInEachNodeWhenEachPlaceHasAnotherConnectorThanBefore() {
		LoggedInUser owner = aMember();
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);
		String tickets = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Tickets Test");
		String objects = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Objects Test");
		String ticketsOfBerlin = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Tickets Berlin");
		String objectsOfBerlin = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Objects Berlin");
		String workflow = makeWorkflow(owner, WorkflowFixture.withEachNodeType(tickets, objects));
		ObjectNode make = WorkflowTemplateRequests.body("Tickets to CMDB", workflow)
			.put("description", "For each team.");
		make.putObject("connectors").put(tickets, "ticketSystem").put(objects, "cmdb");
		String template = makeTemplate(owner, make);

		MvcTestResult use = use(owner, template, "Tickets Berlin",
				Map.of("ticketSystem", ticketsOfBerlin, "cmdb", objectsOfBerlin));

		String key = WorkflowRequests.keyOf(use);
		assertThat(key).as("the workflow key").isNotEqualTo(workflow);
		assertThat(use).hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(use.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		assertThat(WorkflowRequests.fieldsOf(use))
			.containsOnlyKeys("key", "name", "description", "owner", "access", "settings", "appliedSettings", "draft",
					"warnings")
			.containsEntry("name", "Tickets Berlin")
			.containsEntry("description", "For each team.")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, owner))
			.containsEntry("access", "admin")
			.containsEntry("draft", draftOf(WorkflowFixture.withEachNodeType(ticketsOfBerlin, objectsOfBerlin)))
			.containsEntry("warnings", List.of());
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read).as("the read of the new workflow").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read of the new workflow")
			.isEqualTo(WorkflowRequests.fieldsOf(use));
	}

	/// The first workflow has a longest run time of 600 seconds, and the default is 24 hours.
	@Test
	void useGivesNoChoiceInTheSettingsAndTheDefaultsWhenTheFirstWorkflowHasEachSetting() {
		LoggedInUser owner = aMember();
		String template = makeTemplate(owner, WorkflowTemplateRequests.body("Tickets to CMDB",
				makeWorkflow(owner, WorkflowFixture.withEachSetting())));

		MvcTestResult use = use(owner, template, "Tickets Berlin", Map.of());

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), WorkflowRequests.keyOf(use));
		for (MvcTestResult workflow : List.of(use, read)) {
			assertThat(WorkflowRequests.fieldsOf(workflow)).containsEntry("settings", Map.of());
			assertThat(workflow).bodyJson().extractingPath("$.appliedSettings.maxDurationSeconds").isEqualTo(86_400);
			assertThat(workflow).bodyJson()
				.extractingPath("$.appliedSettings.fullLog")
				.isEqualTo(Map.of("enabled", false, "keepSuccessful", 2, "keepFailed", 3));
		}
	}

	@Test
	void useGivesTheDescriptionOfTheBodyWhenTheBodyAndTheWorkflowTemplateHaveOne() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());
		String template = makeTemplate(owner,
				WorkflowTemplateRequests.body("Tickets to CMDB", workflow).put("description", "For each team."));
		ObjectNode body = WorkflowTemplateRequests.useBody("Tickets Berlin", Map.of())
			.put("description", "Only for Berlin.");

		MvcTestResult use = WorkflowTemplateRequests.use(mvc, owner.sessionJwt(), template, body.toString());

		WorkflowRequests.keyOf(use);
		assertThat(WorkflowRequests.fieldsOf(use)).containsEntry("description", "Only for Berlin.");
	}

	@Test
	void useGivesTheDescriptionOfTheWorkflowTemplateWhenTheDescriptionOfTheBodyIsNull() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());
		String template = makeTemplate(owner,
				WorkflowTemplateRequests.body("Tickets to CMDB", workflow).put("description", "For each team."));
		ObjectNode body = WorkflowTemplateRequests.useBody("Tickets Berlin", Map.of()).putNull("description");

		MvcTestResult use = WorkflowTemplateRequests.use(mvc, owner.sessionJwt(), template, body.toString());

		WorkflowRequests.keyOf(use);
		assertThat(WorkflowRequests.fieldsOf(use)).containsEntry("description", "For each team.");
	}

	@Test
	void useGivesAnotherWorkflowAndKeepsTheWorkflowTemplateAsItIsWhenItIsTheSecondUse() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());
		String template = makeTemplate(owner, WorkflowTemplateRequests.body("Tickets to CMDB", workflow));
		Document before = WorkflowTemplateRequests.onlyOneOf(mongo, owner);

		MvcTestResult first = use(owner, template, "Tickets Berlin", Map.of());
		MvcTestResult second = use(owner, template, "Tickets Hamburg", Map.of());

		assertThat(List.of(WorkflowRequests.keyOf(first), WorkflowRequests.keyOf(second))).as("the workflow keys")
			.doesNotHaveDuplicates()
			.doesNotContain(workflow);
		assertThat(StoredWorkflows.countOf(mongo, owner)).as("the workflows of the owner").isEqualTo(3);
		assertThat(WorkflowRequests.fieldsOf(second)).containsEntry("name", "Tickets Hamburg")
			.containsEntry("description", null)
			.containsEntry("draft", draftOf(WorkflowFixture.withASequence()));
		assertThat(WorkflowTemplateRequests.onlyOneOf(mongo, owner)).as("the stored workflow template")
			.isEqualTo(before);
	}

	@Test
	void useGivesTheSameConnectorToEachNodeWhen2PlacesHaveAConnectorOnWhichTheSenderHasOnlyExecute() {
		LoggedInUser sender = aMember();
		LoggedInUser other = aMember();
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, sender);
		String tickets = ConnectorRequests.makeFromTheConnectorDesk(mvc, sender, invoker, "Tickets Test");
		String objects = ConnectorRequests.makeFromTheConnectorDesk(mvc, sender, invoker, "Objects Test");
		String template = makeTemplate(sender, WorkflowTemplateRequests.body("Tickets to CMDB",
				makeWorkflow(sender, WorkflowFixture.withEachNodeType(tickets, objects))));
		String shared = ConnectorRequests.makeWithANewInvoker(mvc, other);
		ConnectorRequests.shareEach(mvc, mongo, other, sender, "execute", shared);

		MvcTestResult use = use(sender, template, "Tickets Berlin",
				Map.of("connector_1", shared, "connector_2", shared));

		WorkflowRequests.keyOf(use);
		assertThat(WorkflowRequests.fieldsOf(use))
			.containsEntry("draft", draftOf(WorkflowFixture.withEachNodeType(shared, shared)))
			.containsEntry("warnings", List.of());
	}

	/// No response of the workflow template has this warning.
	@Test
	void useGivesTheWarningOfASaveWhenALoopOfTheWorkflowTemplateHoldsNoNode() {
		LoggedInUser owner = aMember();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("request_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				""");
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#request_1.rs.body.$.result[*]}\" }");
		String template = makeTemplate(owner, WorkflowTemplateRequests.body("Tickets to CMDB",
				makeWorkflow(owner, WorkflowFixture.withNodes(nodes))));

		MvcTestResult use = use(owner, template, "Tickets Berlin", Map.of());

		WorkflowRequests.keyOf(use);
		List<Map<String, Object>> warnings = JsonPath.read(LoginRequests.bodyOf(use), "$.warnings");
		assertThat(warnings).singleElement()
			.satisfies(warning -> assertThat(warning).containsEntry("alias", "loop_1")
				.containsEntry("path", "/draft/order/1")
				.containsEntry("code", "block-empty"));
	}

	@Test
	void useGivesTheNewWorkflowToTheTenantAdminWhenAMemberOwnsTheWorkflowTemplate() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String template = makeTemplate(owner, WorkflowTemplateRequests.body("Tickets to CMDB",
				makeWorkflow(owner, WorkflowFixture.withEachNodeType(connector))));
		String connectorOfTheAdmin = ConnectorRequests.makeWithANewInvoker(mvc, admin);

		MvcTestResult use = use(admin, template, "Tickets Berlin", Map.of("connector_1", connectorOfTheAdmin));

		WorkflowRequests.keyOf(use);
		assertThat(WorkflowRequests.fieldsOf(use)).containsEntry("owner", LoginRequests.usernameOf(mongo, admin))
			.containsEntry("draft", draftOf(WorkflowFixture.withEachNodeType(connectorOfTheAdmin)));
		assertThat(StoredWorkflows.countOf(mongo, admin)).as("the workflows of the admin").isEqualTo(1);
		assertThat(StoredWorkflows.countOf(mongo, owner)).as("the workflows of the owner").isEqualTo(1);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private String makeWorkflow(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	private String makeTemplate(LoggedInUser owner, ObjectNode body) {
		return WorkflowTemplateRequests
			.keyOf(WorkflowTemplateRequests.make(mvc, owner.sessionJwt(), body.toString()));
	}

	private MvcTestResult use(LoggedInUser sender, String template, String name, Map<String, String> connectors) {
		return WorkflowTemplateRequests.use(mvc, sender.sessionJwt(), template,
				WorkflowTemplateRequests.useBody(name, connectors).toString());
	}

	private static Object draftOf(ObjectNode workflow) {
		return WorkflowRequests.fieldsOf(workflow.toString()).get("draft");
	}

}
