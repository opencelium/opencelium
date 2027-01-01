package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowTemplateViewIntegrationTest {

	private static final String NOT_FOUND = "workflow-template-not-found";

	private static final String FIRST_ETAG = "\"1\"";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowTemplateViewIntegrationTest.class, () -> dataDir);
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
	void readGivesTheFormOfTheMakeWithTheFirstEtagWhenTheOwnerReads() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String workflow = makeWorkflow(owner, WorkflowFixture.withEachNodeType(connector));
		ObjectNode body = WorkflowTemplateRequests.body("Tickets to CMDB", workflow)
			.put("description", "Makes a CI for each open ticket.");
		body.putObject("connectors").put(connector, "ticketSystem");
		MvcTestResult make = WorkflowTemplateRequests.make(mvc, owner.sessionJwt(), body.toString());
		String key = WorkflowTemplateRequests.keyOf(make);

		MvcTestResult read = WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly(FIRST_ETAG);
		assertThat(WorkflowRequests.fieldsOf(read)).isEqualTo(WorkflowRequests.fieldsOf(make))
			.containsEntry("connectors", Map.of("ticketSystem", Map.of("invoker", "Connector Desk")));
		assertThat(read).bodyText().as("the full response").doesNotContain(connector, workflow);
	}

	/// The database does not keep a key with `$` and a decimal as they are.
	@Test
	void readGivesEachKeyAndEachDigitOfTheWorkflowWhenTheDatabaseKeepsThemInAnotherForm() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "query": { "$filter": "open" },
				    "body": { "$set": { "a.b": 1.50, "large": 3000000000 }, "list": [ null, {}, [] ] } } }
				""");
		((ObjectNode) workflow.get("draft")).putObject("layout").putObject("request_1").put("$x", 80);
		String key = WorkflowTemplateRequests.keyOf(make(owner, makeWorkflow(owner, workflow)));

		MvcTestResult read = WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).containsEntry("draft",
				WorkflowRequests.fieldsOf(workflow.toString()).get("draft"));
	}

	@Test
	void readGivesTheWorkflowTemplateWithItsOwnerWhenTheTenantAdminReads() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		String key = WorkflowTemplateRequests.keyOf(make(owner, makeWorkflow(owner, WorkflowFixture.withASequence())));

		MvcTestResult read = WorkflowTemplateRequests.read(mvc, admin.sessionJwt(), key);

		assertThat(read).hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).containsEntry("key", key)
			.containsEntry("owner", LoginRequests.usernameOf(mongo, owner));
	}

	@Test
	void readGivesAdminInAccessWhenTheOwnerOrTheTenantAdminReads() {
		LoggedInUser owner = aMember();
		String key = WorkflowTemplateRequests.makeWithName(mvc, owner, "Tickets to CMDB");

		for (LoggedInUser reader : List.of(owner, anAdmin())) {
			MvcTestResult read = WorkflowTemplateRequests.read(mvc, reader.sessionJwt(), key);

			assertThat(read).hasStatusOk();
			assertThat(WorkflowRequests.fieldsOf(read)).containsEntry("access", "admin");
		}
	}

	@ParameterizedTest(name = "for everyone: {0}, {1}")
	@CsvSource({ "false, view", "false, edit", "false, delete", "false, admin", "true, view", "true, edit",
			"true, delete" })
	void readGivesTheFormOfTheOwnerWithTheLevelOfTheReaderWhenAnEntryGivesIt(boolean everyone, String level) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String key = WorkflowTemplateRequests
			.keyOf(make(owner, makeWorkflow(owner, WorkflowFixture.withEachNodeType(connector))));
		Map<String, Object> expected = new LinkedHashMap<>(
				WorkflowRequests.fieldsOf(WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), key)));
		expected.put("access", level);
		if (everyone) {
			WorkflowTemplateRequests.shareWithEveryone(mvc, owner, level, key);
		}
		else {
			WorkflowTemplateRequests.shareWith(mvc, mongo, owner, reader, level, key);
		}

		MvcTestResult read = WorkflowTemplateRequests.read(mvc, reader.sessionJwt(), key);

		assertThat(read).hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly(FIRST_ETAG);
		assertThat(WorkflowRequests.fieldsOf(read)).isEqualTo(expected);
	}

	@ParameterizedTest(name = "{0} for the reader and {1} for everyone give {2}")
	@CsvSource({ "view, edit, edit", "delete, view, delete" })
	void readGivesTheHigherLevelWhenTheReaderAndEveryoneHaveAnEntry(String ofTheReader, String ofEveryone,
			String higher) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String key = WorkflowTemplateRequests.makeWithName(mvc, owner, "Tickets to CMDB");
		WorkflowTemplateRequests.shareWith(mvc, mongo, owner, reader, ofTheReader, key);
		WorkflowTemplateRequests.shareWithEveryone(mvc, owner, ofEveryone, key);

		MvcTestResult read = WorkflowTemplateRequests.read(mvc, reader.sessionJwt(), key);

		assertThat(read).hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).containsEntry("access", higher);
	}

	@Test
	void fileGivesTheTemplateFileOfTheOwnerWhenTheEntryOfTheReaderIsView() {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String key = WorkflowTemplateRequests.makeWithName(mvc, owner, "Tickets to CMDB");
		MvcTestResult ofTheOwner = WorkflowTemplateRequests.downloadFile(mvc, owner.sessionJwt(), key);
		WorkflowTemplateRequests.shareWith(mvc, mongo, owner, reader, "view", key);

		MvcTestResult ofTheReader = WorkflowTemplateRequests.downloadFile(mvc, reader.sessionJwt(), key);

		assertThat(WorkflowTemplateRequests.fileOf(ofTheReader, "Tickets to CMDB.json"))
			.isEqualTo(WorkflowTemplateRequests.fileOf(ofTheOwner, "Tickets to CMDB.json"));
	}

	/// The test removes the workflow template after the first read, so that the 2 responses for 1 key can be equal.
	@Test
	void readGivesTheResponseOfAnUnknownKeyWhenTheReaderHasAccessOnlyToTheWorkflow() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, other), "admin")))
			.as("the share of the workflow")
			.hasStatusOk();
		String key = WorkflowTemplateRequests.keyOf(make(owner, workflow));

		MvcTestResult withoutAccess = WorkflowTemplateRequests.read(mvc, other.sessionJwt(), key);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(withoutAccess.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").isEmpty();
		mongo.getCollection(WorkflowTemplateRequests.COLLECTION).deleteMany(new Document("owner", owner.userId()));
		MvcTestResult ofAnUnknownKey = WorkflowTemplateRequests.read(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	@Test
	void readGivesNotFoundToTheOwnerOfTheWorkflowWhenAnotherUserMadeTheWorkflowTemplate() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, sender), "view")))
			.as("the share of the workflow")
			.hasStatusOk();
		String key = WorkflowTemplateRequests.keyOf(make(sender, workflow));

		LoginRequests.assertProblem(WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), key), HttpStatus.NOT_FOUND,
				NOT_FOUND);
		assertThat(WorkflowTemplateRequests.read(mvc, sender.sessionJwt(), key)).as("the read of the sender")
			.hasStatusOk();
	}

	@Test
	void readGivesTheSameWorkflowTemplateWhenTheWorkflowDoesNotExistAnyMore() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());
		MvcTestResult make = make(owner, workflow);
		String key = WorkflowTemplateRequests.keyOf(make);
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), workflow)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult read = WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).isEqualTo(WorkflowRequests.fieldsOf(make));
	}

	/// The self-host mode has only 1 tenant, so the test moves the stored workflow template to another one.
	@Test
	void readGivesNotFoundToTheOwnerAndTheTenantAdminWhenTheWorkflowTemplateBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		String key = WorkflowTemplateRequests.keyOf(make(owner, makeWorkflow(owner, WorkflowFixture.withASequence())));
		long moved = mongo.getCollection(WorkflowTemplateRequests.COLLECTION)
			.updateOne(new Document("owner", owner.userId()), new Document("$set", new Document("tenantId", "tenant-a")))
			.getModifiedCount();
		assertThat(moved).as("the workflow templates in the other tenant").isEqualTo(1L);

		LoginRequests.assertProblem(WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), key), HttpStatus.NOT_FOUND,
				NOT_FOUND);
		LoginRequests.assertProblem(WorkflowTemplateRequests.read(mvc, admin.sessionJwt(), key), HttpStatus.NOT_FOUND,
				NOT_FOUND);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	private String makeWorkflow(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	private MvcTestResult make(LoggedInUser sender, String workflow) {
		return WorkflowTemplateRequests.make(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.body("Tickets to CMDB", workflow).toString());
	}

}
