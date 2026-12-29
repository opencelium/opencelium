package io.opencelium.core.trigger.schedule;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleListAllIntegrationTest {

	private static final String SCHEDULES = "schedules";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String WORKFLOW_NOT_FOUND = "workflow-not-found";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleListAllIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeEach
	void removeEachSchedule() {
		mongo.getCollection(SCHEDULES).deleteMany(new Document());
	}

	@Test
	void listGivesTheTenantAdminTheSchedulesOfAnUnsharedWorkflowOnlyWhenTheQueryHasAllTrue() {
		LoggedInUser admin = anAdmin();
		LoggedInUser owner = aMember();
		String sharedWorkflow = aWorkflowOf(owner, "Move tickets");
		share(owner, sharedWorkflow, admin, "view");
		String unshared = make(aMember(), "Sync tickets");
		String shared = make(owner, sharedWorkflow, "Each night");
		String own = make(admin, "Close tickets");

		List<Map<String, @Nullable Object>> withoutAll = listOf(admin);
		MvcTestResult withAllFalse = listWithQuery(admin, "all=false");
		List<Map<String, @Nullable Object>> withAll = listAllOf(admin);

		assertThat(withoutAll).as("the list without all=true").containsExactly(read(admin, own), read(admin, shared));
		assertThat(ScheduleRequests.entriesOf(withAllFalse)).as("the list with all=false").isEqualTo(withoutAll);
		assertThat(withAll).as("the list with all=true")
			.containsExactly(read(admin, own), read(admin, shared), read(admin, unshared));
		assertThat(withAll).extracting(entry -> entry.get("access")).containsOnly("admin");
	}

	@Test
	void listWithAWorkflowKeyGivesTheSchedulesWhenTheTenantAdminHasNoAclEntry() {
		LoggedInUser admin = anAdmin();
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String key = make(owner, workflow, "Each night");
		make(owner, "Close tickets");

		MvcTestResult list = listWithQuery(admin, ScheduleRequests.workflowQuery(workflow));

		assertThat(ScheduleRequests.entriesOf(list)).as("the schedules of the workflow")
			.containsExactly(read(admin, key));
	}

	@Test
	void listWithAllTrueAndAWorkflowKeyGivesOnlyTheSchedulesOfTheWorkflowWhenTheTenantAdminAsks() {
		LoggedInUser admin = anAdmin();
		String workflow = aWorkflowOf(aMember(), "Sync tickets");
		String key = make(admin, workflow, "Each night");
		make(aMember(), "Close tickets");

		MvcTestResult ofTheWorkflow = listWithQuery(admin,
				ScheduleRequests.ALL_QUERY + "&" + ScheduleRequests.workflowQuery(workflow));
		MvcTestResult ofAnUnknownKey = listWithQuery(admin,
				ScheduleRequests.ALL_QUERY + "&" + ScheduleRequests.workflowQuery("4d1e90"));

		assertThat(ScheduleRequests.entriesOf(ofTheWorkflow)).as("the schedules of the workflow")
			.containsExactly(read(admin, key));
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
	}

	@Test
	void listWithAllTrueGivesAccessDeniedWhenTheSenderIsNotTheTenantAdmin() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String shared = aWorkflowOf(owner, "Sync tickets");
		share(owner, shared, sender, "admin");
		make(owner, shared, "Each night");
		String own = aWorkflowOf(sender, "Close tickets");
		make(sender, own, "Each night");

		MvcTestResult all = listWithQuery(sender, ScheduleRequests.ALL_QUERY);
		MvcTestResult allOfTheOwnWorkflow = listWithQuery(sender,
				ScheduleRequests.ALL_QUERY + "&" + ScheduleRequests.workflowQuery(own));

		LoginRequests.assertProblem(all, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		LoginRequests.assertProblem(allOfTheOwnWorkflow, HttpStatus.FORBIDDEN, ACCESS_DENIED);
	}

	@Test
	void listLeavesOutAScheduleWhenItBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String kept = make(owner, workflow, "Each day");
		String ofAnotherTenant = make(owner, workflow, "Each night");
		assertThat(mongo.getCollection(SCHEDULES)
			.updateOne(new Document("_id", ofAnotherTenant),
					new Document("$set", new Document("tenantId", "another-tenant")))
			.getModifiedCount()).as("the schedules of the other tenant").isEqualTo(1L);

		MvcTestResult ofTheWorkflow = listWithQuery(owner, ScheduleRequests.workflowQuery(workflow));

		assertThat(listOf(owner)).as("the list of the owner").containsExactly(read(owner, kept));
		assertThat(ScheduleRequests.entriesOf(ofTheWorkflow)).as("the schedules of the workflow")
			.containsExactly(read(owner, kept));
		LoggedInUser admin = anAdmin();
		assertThat(listAllOf(admin)).as("the list with all=true").containsExactly(read(admin, kept));
	}

	@Test
	void listLeavesOutAScheduleWhenItsWorkflowIsMissing() {
		LoggedInUser owner = aMember();
		String kept = make(owner, "Close tickets");
		String missing = aWorkflowOf(owner, "Sync tickets");
		make(owner, missing, "Each night");
		assertThat(mongo.getCollection(StoredWorkflows.COLLECTION)
			.deleteOne(new Document("_id", missing))
			.getDeletedCount()).as("the removed workflows").isEqualTo(1L);

		assertThat(listOf(owner)).as("the list of the owner").containsExactly(read(owner, kept));
		LoggedInUser admin = anAdmin();
		assertThat(listAllOf(admin)).as("the list with all=true").containsExactly(read(admin, kept));
	}

	private List<Map<String, @Nullable Object>> listOf(LoggedInUser reader) {
		return ScheduleRequests.entriesOf(ScheduleRequests.list(mvc, reader.sessionJwt()));
	}

	private List<Map<String, @Nullable Object>> listAllOf(LoggedInUser reader) {
		return ScheduleRequests.entriesOf(listWithQuery(reader, ScheduleRequests.ALL_QUERY));
	}

	private MvcTestResult listWithQuery(LoggedInUser reader, String query) {
		return ScheduleRequests.listWithQuery(mvc, reader.sessionJwt(), query);
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return ScheduleRequests.fieldsOf(ScheduleRequests.read(mvc, reader.sessionJwt(), key));
	}

	private String make(LoggedInUser owner, String nameOfANewWorkflow) {
		return make(owner, aWorkflowOf(owner, nameOfANewWorkflow), "Each night");
	}

	private String make(LoggedInUser sender, String workflow, String name) {
		return ScheduleRequests.keyOf(ScheduleRequests.make(mvc, sender.sessionJwt(),
				ScheduleRequests.makeBody(workflow, name, "0 30 2 * * *", true)));
	}

	private String aWorkflowOf(LoggedInUser owner, String name) {
		String workflow = WorkflowFixture.withSettings("{ \"timeZone\": \"Europe/Berlin\" }")
			.put("name", name)
			.toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private void share(LoggedInUser owner, String workflow, LoggedInUser user, String level) {
		String body = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, body)).as("the share of the workflow")
			.hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

}
