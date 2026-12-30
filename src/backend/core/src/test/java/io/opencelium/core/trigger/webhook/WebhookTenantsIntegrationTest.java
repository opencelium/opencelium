package io.opencelium.core.trigger.webhook;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import com.mongodb.client.MongoClient;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.ApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexField;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.config.mongo.MongoConnectionResolver;
import io.opencelium.core.testsupport.CloudStart;
import io.opencelium.core.testsupport.CloudTenant;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;

/// The database of the test class is the system database, and each tenant has a database of its own. Without the print
/// of a failed request: the body of a make has the access key.
@MongoIntegrationTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookTenantsIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	private static final String WEBHOOK_TENANTS = "webhook_tenants";

	/// Gives the tenants of each test an ID of their own.
	private static int tests;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		CloudStart.register(registry, WebhookTenantsIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	MongoConnectionResolver mongoConnectionResolver;

	static MongoConnectionResolver mongoConnectionResolver() {
		return CloudTenant.databasesFor(WebhookTenantsIntegrationTest.class);
	}

	@MockitoSpyBean
	WebhookTenantsRepository webhookTenants;

	@Autowired
	MockMvcTester mvc;

	/// Of the system database.
	@Autowired
	MongoTemplate mongo;

	@Autowired
	MongoClient client;

	private CloudTenant acme;

	private CloudTenant globex;

	@BeforeEach
	void removeTheWebhookKeysAndMakeTheTenants(@Autowired ApplicationContext application) {
		mongo.getCollection(WEBHOOK_TENANTS).deleteMany(new Document());
		tests++;
		acme = CloudTenant.withAMember(application, "acme-" + tests);
		globex = CloudTenant.withAMember(application, "globex-" + tests);
	}

	@AfterAll
	static void dropTheDatabasesOfTheTenants() {
		CloudTenant.dropTheDatabases(WebhookTenantsIntegrationTest.class);
	}

	@Test
	void theSystemDatabaseHoldsOnlyTheKeyAndTheTenantOfEachWebhookWhen2TenantsMakeWebhooks() {
		String ofAcme = WebhookRequests.keyOf(make(acme));
		String ofGlobex = WebhookRequests.keyOf(make(globex));

		assertThat(webhookKeysOfTheInstallation()).containsExactlyInAnyOrder(Set.of(ofAcme, acme.id().value()),
				Set.of(ofGlobex, globex.id().value()));
		assertThat(mongo.collectionExists(WEBHOOKS)).as("webhooks in the system database").isFalse();
		assertThat(webhooksOf(acme)).as("the webhooks of the first tenant")
			.extracting(stored -> stored.get("_id"), stored -> stored.get("tenantId"))
			.containsExactly(tuple(ofAcme, acme.id().value()));
		assertThat(webhooksOf(globex)).as("the webhooks of the second tenant")
			.extracting(stored -> stored.get("_id"), stored -> stored.get("tenantId"))
			.containsExactly(tuple(ofGlobex, globex.id().value()));
	}

	@Test
	void readGivesTheWebhookOnlyToItsTenantWhenAnotherTenantKnowsTheKey() {
		String ofAcme = WebhookRequests.keyOf(make(acme));

		MvcTestResult ofItsTenant = read(acme, ofAcme);
		MvcTestResult ofTheOtherTenant = read(globex, ofAcme);

		assertThat(WebhookRequests.fieldsOf(ofItsTenant)).containsEntry("key", ofAcme);
		LoginRequests.assertProblem(ofTheOtherTenant, HttpStatus.NOT_FOUND, "webhook-not-found");
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeGivesWebhookNotFoundAndChangesNothingWhenAnotherTenantKnowsTheKey(WebhookWrite write) {
		String ofAcme = WebhookRequests.keyOf(make(acme));
		List<Document> before = webhooksOf(acme);

		MvcTestResult ofTheOtherTenant = write.send(mvc, globex.sessionJwt(), ofAcme);

		LoginRequests.assertProblem(ofTheOtherTenant, HttpStatus.NOT_FOUND, "webhook-not-found");
		assertThat(webhooksOf(acme)).as("the webhooks of the first tenant").isEqualTo(before);
		assertThat(webhookKeysOfTheInstallation()).containsExactly(Set.of(ofAcme, acme.id().value()));
	}

	@Test
	void deleteRemovesTheWebhookKeyFromTheSystemDatabaseWhenTheTenantDeletesItsWebhook() {
		String deleted = WebhookRequests.keyOf(make(acme));
		String ofGlobex = WebhookRequests.keyOf(make(globex));

		MvcTestResult delete = WebhookRequests.delete(mvc, acme.sessionJwt(), deleted);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(webhooksOf(acme)).as("the webhooks of the first tenant").isEmpty();
		assertThat(webhooksOf(globex)).as("the webhooks of the second tenant").hasSize(1);
		assertThat(webhookKeysOfTheInstallation()).containsExactly(Set.of(ofGlobex, globex.id().value()));
	}

	@Test
	void deleteOfAWorkflowRemovesOnlyItsWebhookKeysFromTheSystemDatabaseWhen2TenantsHaveWebhooks() {
		String workflow = aWorkflowOf(acme);
		WebhookRequests.keyOf(make(acme, workflow));
		WebhookRequests.keyOf(make(acme, workflow));
		String ofGlobex = WebhookRequests.keyOf(make(globex));

		MvcTestResult delete = WorkflowRequests.delete(mvc, acme.sessionJwt(), workflow);

		assertThat(delete).as("the delete of the workflow").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(webhooksOf(acme)).as("the webhooks of the first tenant").isEmpty();
		assertThat(webhooksOf(globex)).as("the webhooks of the second tenant").hasSize(1);
		assertThat(webhookKeysOfTheInstallation()).containsExactly(Set.of(ofGlobex, globex.id().value()));
	}

	/// MongoDB also accepts an index on a field that no document has.
	@Test
	void theDatabaseOfEachTenantHasAnIndexOnTheTenantAndTheWorkflowWhenCoreKeepsAWebhook() {
		for (CloudTenant tenant : List.of(acme, globex)) {
			WebhookRequests.keyOf(make(tenant));

			assertThat(databaseOf(tenant).indexOps(WEBHOOKS).getIndexInfo()).as("the indexes of %s", tenant.id())
				.map(index -> index.getIndexFields().stream().map(IndexField::getKey).toList())
				.contains(List.of("tenantId", "workflowKey"));
			assertThat(webhooksOf(tenant)).singleElement()
				.satisfies(stored -> assertThat(stored).containsKeys("tenantId", "workflowKey"));
		}
	}

	/// The system database refuses the first write. A webhook without its webhook key there would never get a call.
	@Test
	void makeKeepsNoWebhookWhenTheSystemDatabaseDoesNotKeepItsKey() {
		MvcTestResult refused = makeWhileEachWriteIsRefused(mongo, WEBHOOK_TENANTS);

		assertThat(isASuccess(refused)).as("the refused make is a success").isFalse();
		assertThat(webhooksOf(acme)).as("the webhooks after the refused make").isEmpty();
		String key = WebhookRequests.keyOf(make(acme));
		assertThat(WebhookRequests.fieldsOf(read(acme, key))).containsEntry("key", key);
	}

	/// The database of the tenant refuses the second write, as when the process ends between the 2 writes.
	@Test
	void makeKeepsOnlyTheWebhookKeyInTheSystemDatabaseWhenTheDatabaseOfTheTenantDoesNotKeepTheWebhook() {
		MvcTestResult refused = makeWhileEachWriteIsRefused(databaseOf(acme), WEBHOOKS);

		assertThat(isASuccess(refused)).as("the refused make is a success").isFalse();
		assertThat(webhooksOf(acme)).as("the webhooks after the refused make").isEmpty();
		List<Document> keys = mongo.getCollection(WEBHOOK_TENANTS).find().into(new ArrayList<>());
		assertThat(keys).as("the webhook keys of the installation").hasSize(1);
		LoginRequests.assertProblem(read(acme, keys.getFirst().getString("_id")), HttpStatus.NOT_FOUND,
				"webhook-not-found");
		String key = WebhookRequests.keyOf(make(acme));
		assertThat(WebhookRequests.fieldsOf(read(acme, key))).containsEntry("key", key);
	}

	@Test
	void makeGivesAnotherWebhookKeyWhenAnotherTenantHasTheFirstOne() {
		AtomicReference<String> taken = new AtomicReference<>();
		willAnswer(write -> {
			String key = write.getArgument(0);
			if (taken.compareAndSet(null, key)) {
				mongo.getCollection(WEBHOOK_TENANTS)
					.insertOne(new Document("_id", key).append("tenantId", globex.id().value()));
			}
			return write.callRealMethod();
		}).given(webhookTenants).keepIfNew(any(), any());

		String key = WebhookRequests.keyOf(make(acme));

		assertThat(key).as("the webhook key").isNotEqualTo(taken.get());
		assertThat(webhookKeysOfTheInstallation()).containsExactlyInAnyOrder(Set.of(taken.get(), globex.id().value()),
				Set.of(key, acme.id().value()));
		assertThat(webhooksOf(acme)).as("the webhooks of the tenant").extracting(stored -> stored.get("_id"))
			.containsExactly(key);
	}

	private MvcTestResult makeWhileEachWriteIsRefused(MongoTemplate database, String collection) {
		String workflow = aWorkflowOf(acme);
		refuseEachWrite(database, collection, true);
		try {
			return make(acme, workflow);
		}
		finally {
			refuseEachWrite(database, collection, false);
		}
	}

	private MvcTestResult make(CloudTenant tenant) {
		return make(tenant, aWorkflowOf(tenant));
	}

	private String aWorkflowOf(CloudTenant tenant) {
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, tenant.sessionJwt(), WorkflowFixture.withoutARequest().toString()));
	}

	private MvcTestResult make(CloudTenant tenant, String workflow) {
		return WebhookRequests.make(mvc, tenant.sessionJwt(), WebhookRequests.makeBody(workflow, "Ticket system"));
	}

	private MvcTestResult read(CloudTenant tenant, String key) {
		return WebhookRequests.read(mvc, tenant.sessionJwt(), key);
	}

	private static boolean isASuccess(MvcTestResult response) {
		return response.getUnresolvedException() == null
				&& HttpStatus.valueOf(response.getResponse().getStatus()).is2xxSuccessful();
	}

	/// The values of each entry, without the class name that Spring Data can add.
	private List<Set<Object>> webhookKeysOfTheInstallation() {
		List<Document> entries = mongo.getCollection(WEBHOOK_TENANTS).find().into(new ArrayList<>());
		entries.forEach(entry -> entry.remove("_class"));
		return entries.stream().map(entry -> Set.copyOf(entry.values())).toList();
	}

	private List<Document> webhooksOf(CloudTenant tenant) {
		return databaseOf(tenant).getCollection(WEBHOOKS).find().into(new ArrayList<>());
	}

	private MongoTemplate databaseOf(CloudTenant tenant) {
		return tenant.mongo(client, WebhookTenantsIntegrationTest.class);
	}

	private static void refuseEachWrite(MongoTemplate database, String collection, boolean refuse) {
		if (!database.collectionExists(collection)) {
			database.createCollection(collection);
		}
		Document rule = refuse ? new Document("neverThere", new Document("$exists", true)) : new Document();
		database.getDb().runCommand(new Document("collMod", collection).append("validator", rule));
	}

}
