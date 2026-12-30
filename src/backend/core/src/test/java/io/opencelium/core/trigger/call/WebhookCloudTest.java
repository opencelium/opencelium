package io.opencelium.core.trigger.call;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.mongodb.client.MongoClient;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.ApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.config.mongo.MongoConnectionResolver;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.CloudStart;
import io.opencelium.core.testsupport.CloudTenant;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.trigger.webhook.CalledWebhookService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// The database of the test class is the system database, and each tenant has a database of its own. Without the print
/// of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookCloudTest {

	private static final Duration LONGEST_RUN = Duration.ofSeconds(15);

	/// Gives the tenants of each test an ID of their own.
	private static int tests;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		CloudStart.register(registry, WebhookCloudTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@TestBean
	MongoConnectionResolver mongoConnectionResolver;

	static MongoConnectionResolver mongoConnectionResolver() {
		return CloudTenant.databasesFor(WebhookCloudTest.class);
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	/// Of the system database.
	@Autowired
	MongoTemplate mongo;

	@Autowired
	MongoClient client;

	@Autowired
	TenantRunner tenants;

	@Autowired
	CalledWebhookService webhooks;

	private CloudTenant acme;

	private CloudTenant globex;

	@BeforeEach
	void makeTheTenants(@Autowired ApplicationContext application) {
		tests++;
		acme = CloudTenant.withAMember(application, "acme-" + tests);
		globex = CloudTenant.withAMember(application, "globex-" + tests);
	}

	@AfterAll
	static void dropTheDatabasesOfTheTenants() {
		CloudTenant.dropTheDatabases(WebhookCloudTest.class);
	}

	@Test
	void callStartsARunOnlyInTheTenantOfTheWebhookWhen2TenantsHaveAWebhook() throws Exception {
		Webhook ofAcme = aWebhookOf(acme, "link-only");
		Webhook ofGlobex = aWebhookOf(globex, "link-and-key");
		WebhookCalls calls = new WebhookCalls(port);

		String runOfAcme = WebhookCalls.runOf(calls.withTheLink("GET", ofAcme));
		String runOfGlobex = WebhookCalls.runOf(calls.withTheHeader(ofGlobex));

		assertCompletes(acme, runOfAcme, ofAcme);
		assertCompletes(globex, runOfGlobex, ofGlobex);
		assertThat(runIdsOf(acme)).as("the runs of the first tenant").containsExactly(runOfAcme);
		assertThat(runIdsOf(globex)).as("the runs of the second tenant").containsExactly(runOfGlobex);
		assertThat(StoredRuns.count(mongo)).as("the runs in the system database").isZero();
		assertThat(RunRequests.read(mvc, globex.sessionJwt(), runOfAcme)).as("the read by the other tenant")
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void callGives404AndStartsNoRunWhenTheAccessKeyIsTheOneOfAWebhookOfAnotherTenant() throws Exception {
		Webhook ofAcme = aWebhookOf(acme, "link-only");
		Webhook ofGlobex = aWebhookOf(globex, "link-only");

		var call = new WebhookCalls(port).withTheLink("GET", new Webhook(ofAcme.key(), ofGlobex.accessKey()));

		assertThat(call.statusCode()).as("the status code").isEqualTo(404);
		assertThat(runIdsOf(acme)).as("the runs of the first tenant").isEmpty();
		assertThat(runIdsOf(globex)).as("the runs of the second tenant").isEmpty();
	}

	@Test
	void listShowsOnlyTheWebhookTheLastRunAndTheRefusedCallsOfTheTenantWhen2TenantsHaveAWebhook() throws Exception {
		Webhook ofAcme = aWebhookOf(acme, "link-and-key");
		Webhook ofGlobex = aWebhookOf(globex, "link-and-key");
		WebhookCalls calls = new WebhookCalls(port);
		String run = WebhookCalls.runOf(calls.withTheHeader(ofAcme));
		assertCompletes(acme, run, ofAcme);
		WebhookCalls.assertNotFound(calls.withTheLink("GET", ofGlobex));

		Map<String, @Nullable Object> entryOfAcme = theOnlyEntryOfTheListOf(acme);
		Map<String, @Nullable Object> entryOfGlobex = theOnlyEntryOfTheListOf(globex);

		assertThat(entryOfAcme).as("the webhook of the first tenant")
			.containsEntry("key", ofAcme.key())
			.containsEntry("refused", WebhookRequests.noRefusedCall())
			.extractingByKey("lastRun", InstanceOfAssertFactories.MAP)
			.containsEntry("run", run);
		assertThat(entryOfGlobex).as("the webhook of the second tenant")
			.containsEntry("key", ofGlobex.key())
			.containsEntry("lastRun", null)
			.extractingByKey("refused", InstanceOfAssertFactories.MAP)
			.containsEntry("count", 1)
			.containsEntry("code", "wrong-call-form");
	}

	private Map<String, @Nullable Object> theOnlyEntryOfTheListOf(CloudTenant tenant) {
		List<Map<String, @Nullable Object>> list = WebhookRequests
			.entriesOf(WebhookRequests.list(mvc, tenant.sessionJwt()));
		assertThat(list).as("the list of the tenant").hasSize(1);
		return list.getFirst();
	}

	@Test
	void deleteKeepsTheWebhookWhenItsKeyBelongsToAnotherTenant() throws Exception {
		Webhook ofGlobex = aWebhookOf(globex, "link-only");

		tenants.run(acme.id(), () -> webhooks.delete(ofGlobex.key()));

		assertCompletes(globex, WebhookCalls.runOf(new WebhookCalls(port).withTheLink("GET", ofGlobex)), ofGlobex);
	}

	private void assertCompletes(CloudTenant tenant, String run, Webhook webhook) {
		await().atMost(LONGEST_RUN)
			.untilAsserted(() -> assertThat(read(tenant, run)).as("the run record")
				.containsEntry("state", "completed")
				.containsEntry("startedBy",
						Map.of("kind", "webhook", "webhook", webhook.key(), "name", "Ticket system")));
	}

	private Map<String, Object> read(CloudTenant tenant, String run) {
		MvcTestResult read = RunRequests.read(mvc, tenant.sessionJwt(), run);
		assertThat(read).as("the read of the run").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
	}

	private List<String> runIdsOf(CloudTenant tenant) {
		return tenant.mongo(client, WebhookCloudTest.class)
			.getCollection(StoredRuns.COLLECTION)
			.find()
			.map(stored -> stored.getString("_id"))
			.into(new ArrayList<>());
	}

	private Webhook aWebhookOf(CloudTenant tenant, String callForm) {
		String workflow = WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, tenant.sessionJwt(), WorkflowFixture.withoutARequest().toString()));
		return WebhookCalls.make(mvc, tenant.sessionJwt(), workflow, callForm);
	}

}
