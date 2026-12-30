package io.opencelium.core.trigger.call;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.mongodb.client.MongoClient;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.config.mongo.MongoConnectionResolver;
import io.opencelium.core.testsupport.CloudStart;
import io.opencelium.core.testsupport.CloudTenant;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SignedWebhookRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.SignedBody;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.SignedWebhookRequests.GITHUB_SIGNATURE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// The database of the test class is the system database, and each tenant has a database of its own. Without the print
/// of a failed request: the body of a make has the signature key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookSignedCloudTest {

	private static final Duration LONGEST_RUN = Duration.ofSeconds(15);

	private static final String OF_ACME = SignedBody.HELLO.signature();

	private static final String OF_GLOBEX = SignedBody.HELLO_WITH_ANOTHER_SIGNATURE_KEY;

	/// Gives the tenants of each test an ID of their own.
	private static int tests;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		CloudStart.register(registry, WebhookSignedCloudTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@TestBean
	MongoConnectionResolver mongoConnectionResolver;

	static MongoConnectionResolver mongoConnectionResolver() {
		return CloudTenant.databasesFor(WebhookSignedCloudTest.class);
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

	private CloudTenant acme;

	private CloudTenant globex;

	private String webhookOfAcme;

	private String webhookOfGlobex;

	@BeforeEach
	void makeTheTenantsWithAWebhook(@Autowired ApplicationContext application) {
		tests++;
		acme = CloudTenant.withAMember(application, "acme-" + tests);
		globex = CloudTenant.withAMember(application, "globex-" + tests);
		webhookOfAcme = aWebhookOf(acme, SignedBody.SIGNATURE_KEY);
		webhookOfGlobex = aWebhookOf(globex, SignedBody.ANOTHER_SIGNATURE_KEY);
	}

	@AfterAll
	static void dropTheDatabasesOfTheTenants() {
		CloudTenant.dropTheDatabases(WebhookSignedCloudTest.class);
	}

	@Test
	void callStartsARunOnlyInTheTenantOfTheWebhookWhen2TenantsHaveASignedWebhook() throws Exception {
		String runOfAcme = WebhookCalls.runOf(call(webhookOfAcme, OF_ACME));
		String runOfGlobex = WebhookCalls.runOf(call(webhookOfGlobex, OF_GLOBEX));

		assertCompletes(acme, runOfAcme, webhookOfAcme);
		assertCompletes(globex, runOfGlobex, webhookOfGlobex);
		assertThat(runIdsOf(acme)).as("the runs of the first tenant").containsExactly(runOfAcme);
		assertThat(runIdsOf(globex)).as("the runs of the second tenant").containsExactly(runOfGlobex);
		assertThat(StoredRuns.count(mongo)).as("the runs in the system database").isZero();
	}

	@Test
	void callGives404AndStartsNoRunWhenTheSignatureIsTheOneWithTheSignatureKeyOfAnotherTenant() throws Exception {
		String run = WebhookCalls.runOf(call(webhookOfAcme, OF_ACME));
		assertCompletes(acme, run, webhookOfAcme);

		WebhookCalls.assertNotFound(call(webhookOfAcme, OF_GLOBEX));
		WebhookCalls.assertNotFound(call(webhookOfGlobex, OF_ACME));

		assertThat(runIdsOf(acme)).as("the runs of the first tenant").containsExactly(run);
		assertThat(runIdsOf(globex)).as("the runs of the second tenant").isEmpty();
	}

	private HttpResponse<String> call(String webhook, String signature) throws Exception {
		return new WebhookCalls(port).signed(webhook, Map.of("X-Hub-Signature-256", "sha256=" + signature),
				SignedBody.HELLO);
	}

	private void assertCompletes(CloudTenant tenant, String run, String webhook) {
		await().atMost(LONGEST_RUN)
			.untilAsserted(() -> assertThat(read(tenant, run)).as("the run record")
				.containsEntry("state", "completed")
				.containsEntry("startedBy", Map.of("kind", "webhook", "webhook", webhook, "name", "Ticket system")));
	}

	private Map<String, Object> read(CloudTenant tenant, String run) {
		MvcTestResult read = RunRequests.read(mvc, tenant.sessionJwt(), run);
		assertThat(read).as("the read of the run").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
	}

	private List<String> runIdsOf(CloudTenant tenant) {
		return tenant.mongo(client, WebhookSignedCloudTest.class)
			.getCollection(StoredRuns.COLLECTION)
			.find()
			.map(stored -> stored.getString("_id"))
			.into(new ArrayList<>());
	}

	private String aWebhookOf(CloudTenant tenant, String signatureKey) {
		String workflow = WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, tenant.sessionJwt(), WorkflowFixture.withoutARequest().toString()));
		return SignedWebhookRequests.make(mvc, tenant.sessionJwt(), workflow, GITHUB_SIGNATURE, signatureKey).key();
	}

}
