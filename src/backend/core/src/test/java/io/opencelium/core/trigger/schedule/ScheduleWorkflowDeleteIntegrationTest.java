package io.opencelium.core.trigger.schedule;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleWorkflowDeleteIntegrationTest {

	private static final String SCHEDULES = "schedules";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleWorkflowDeleteIntegrationTest.class, () -> dataDir);
	}

	@MockitoSpyBean
	TenantDocuments documents;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@BeforeEach
	void removeEachSchedule() {
		mongo.getCollection(SCHEDULES).deleteMany(new Document());
	}

	@Test
	void deleteOfAWorkflowDeletesOnlyItsSchedulesWhenTheOwnerHas2WorkflowsWithSchedules() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String on = aScheduleOf(owner, workflow, true);
		String off = aScheduleOf(owner, workflow, false);
		String ofTheOtherWorkflow = aScheduleOf(owner, aWorkflowOf(owner, "Sync orders"), true);
		Map<String, @Nullable Object> otherBefore = read(owner, ofTheOtherWorkflow);

		MvcTestResult delete = WorkflowRequests.delete(mvc, owner.sessionJwt(), workflow);

		assertThat(delete).as("the delete of the workflow").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, on);
		assertGone(owner, off);
		assertThat(read(owner, ofTheOtherWorkflow)).as("the schedule of the other workflow").isEqualTo(otherBefore);
	}

	/// The access changes after its first examination and directly before the write of the delete.
	@Test
	void deleteOfAWorkflowKeepsItsSchedulesUntilTheWorkflowIsGoneWhenTheSenderLosesTheAccessLevelDelete() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String key = aScheduleOf(owner, workflow, true);
		setLevel(workflow, sender, "delete");
		Map<String, @Nullable Object> before = read(owner, key);
		AtomicBoolean otherWrite = beforeTheDeleteOfAWorkflow(() -> setLevel(workflow, sender, "edit"));

		MvcTestResult refused = WorkflowRequests.delete(mvc, sender.sessionJwt(), workflow);

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(refused, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(read(owner, key)).as("the schedule after the refused delete").isEqualTo(before);
		setLevel(workflow, sender, "delete");
		assertThat(WorkflowRequests.delete(mvc, sender.sessionJwt(), workflow))
			.as("the delete with the access level delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
	}

	/// The self-host mode has only 1 tenant, so the test moves 1 of the 2 stored schedules to another tenant.
	@Test
	void deleteOfAWorkflowDeletesNoScheduleOfAnotherTenantWhenTheScheduleHasTheSameWorkflowKey() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String key = aScheduleOf(owner, workflow, true);
		String elsewhere = aScheduleOf(owner, workflow, true);
		mongo.getCollection(SCHEDULES)
			.updateOne(new Document("_id", elsewhere),
					new Document("$set", new Document("tenantId", "another-tenant")));
		Document elsewhereBefore = findScheduleDocument(elsewhere);

		MvcTestResult delete = WorkflowRequests.delete(mvc, owner.sessionJwt(), workflow);

		assertThat(delete).as("the delete of the workflow").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
		assertThat(findScheduleDocument(elsewhere)).as("the schedule of the other tenant").isNotNull()
			.isEqualTo(elsewhereBefore)
			.containsEntry("tenantId", "another-tenant");
	}

	private AtomicBoolean beforeTheDeleteOfAWorkflow(Runnable otherWrite) {
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(invocation -> {
			Class<?> type = invocation.getArgument(0);
			if (mongo.getCollectionName(type).equals(StoredWorkflows.COLLECTION) && done.compareAndSet(false, true)) {
				otherWrite.run();
			}
			return invocation.callRealMethod();
		}).given(documents).delete(any(), any());
		return done;
	}

	/// The stored document counts too: without its workflow, a schedule gives 404 also when core still keeps it.
	private void assertGone(LoggedInUser reader, String key) {
		LoginRequests.assertProblem(ScheduleRequests.read(mvc, reader.sessionJwt(), key), HttpStatus.NOT_FOUND,
				"schedule-not-found");
		assertThat(findScheduleDocument(key)).as("the stored document of the schedule").isNull();
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return ScheduleRequests.fieldsOf(ScheduleRequests.read(mvc, reader.sessionJwt(), key));
	}

	private @Nullable Document findScheduleDocument(String key) {
		return mongo.getCollection(SCHEDULES).find(new Document("_id", key)).first();
	}

	private void setLevel(String workflow, LoggedInUser user, String level) {
		StoredWorkflows.setField(mongo, workflow, "acl", List.of(userEntry(user, level)));
	}

	private String aScheduleOf(LoggedInUser owner, String workflow, boolean enabled) {
		return ScheduleRequests.keyOf(ScheduleRequests.make(mvc, owner.sessionJwt(),
				ScheduleRequests.makeBody(workflow, "Each night", "0 30 2 * * *", enabled)));
	}

	private String aWorkflowOf(LoggedInUser owner, String name) {
		String workflow = WorkflowFixture.withoutARequest().put("name", name).toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
