package io.opencelium.core.trigger.schedule;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexField;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleIndexesTest {

	private static final String SCHEDULES = "schedules";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleIndexesTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/// Core makes the indexes of a tenant collection before its first operation on it, not at the start.
	@BeforeEach
	void makeASchedule() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String workflow = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withoutARequest().toString()));
		String body = ScheduleRequests.makeBody(workflow, "Each night", "0 30 2 * * *", true);
		ScheduleRequests.keyOf(ScheduleRequests.make(mvc, owner.sessionJwt(), body));
	}

	@Test
	void indexesHaveAnIndexOnTheTenantAndTheWorkflowWhenCoreKeepsASchedule() {
		assertThat(fieldsOfEachIndex()).contains(List.of("tenantId", "workflowKey"));
	}

	/// The time comes last: the search is for the schedules that are on, with a time before a moment.
	@Test
	void indexesHaveAnIndexOnTheTenantAndEnabledAndTheNextTimeWhenCoreKeepsASchedule() {
		assertThat(fieldsOfEachIndex()).contains(List.of("tenantId", "enabled", "nextRunAt"));
	}

	/// MongoDB also accepts an index on a field that no document has.
	@Test
	void storedScheduleHasEachFieldOfTheIndexesWhenCoreKeepsASchedule() {
		assertThat(mongo.getCollection(SCHEDULES).find()).as("the stored schedules")
			.isNotEmpty()
			.allSatisfy(stored -> assertThat(stored).containsKeys("tenantId", "workflowKey", "enabled", "nextRunAt"));
	}

	private List<List<String>> fieldsOfEachIndex() {
		return mongo.indexOps(SCHEDULES).getIndexInfo().stream()
			.map(info -> info.getIndexFields().stream().map(IndexField::getKey).toList())
			.toList();
	}

}
