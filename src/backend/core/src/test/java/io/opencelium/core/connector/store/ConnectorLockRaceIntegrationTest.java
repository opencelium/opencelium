package io.opencelium.core.connector.store;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.bson.Document;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.willAnswer;

/// A lock of the sender between the first examination of a change and its write. Core reads the connector again
/// directly before the write, and a spy on that second read locks the sender. Core then keeps nothing and no secret of
/// the refused change.
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorLockRaceIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String TENANT_SECRETS = "tenant_secrets";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorLockRaceIntegrationTest.class, () -> dataDir);
	}

	@MockitoSpyBean
	ConnectorRepository repository;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@ParameterizedTest(name = "the change of the values: {0}")
	@ValueSource(booleans = { false, true })
	void changeGivesAccessDeniedAndKeepsNothingWhenTheOwnerIsLockedBeforeTheWrite(boolean ofTheValues) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		Document before = stored(key);
		List<String> secretsBefore = secretIds();
		AtomicBoolean locked = lockBeforeTheSecondRead(owner);

		MvcTestResult change = ofTheValues
				? ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
						"{\"values\": {\"apiKey\": \"Key-" + UUID.randomUUID() + "\"}}")
				: ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG, "{\"name\": \"Desk Test\"}");

		assertThat(locked).as("the lock ran before the write").isTrue();
		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(stored(key)).as("the stored connector").isEqualTo(before);
		assertThat(secretIds()).as("the secrets of the tenant").containsExactlyInAnyOrderElementsOf(secretsBefore);
	}

	/// The lock runs on another thread, so that the login of the change stays as it is.
	private AtomicBoolean lockBeforeTheSecondRead(LoggedInUser sender) {
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		AtomicInteger reads = new AtomicInteger();
		AtomicBoolean locked = new AtomicBoolean();
		willAnswer(invocation -> {
			if (reads.incrementAndGet() == 2) {
				CompletableFuture
					.runAsync(() -> assertThat(
							UserRequests.change(mvc, defaultAdmin, sender.userId(), "{\"locked\": true}"))
						.as("the lock of the sender").hasStatusOk())
					.join();
				locked.set(true);
			}
			return invocation.callRealMethod();
		}).given(repository).findWithAccessByKey(anyString(), anyString());
		return locked;
	}

	private Document stored(String key) {
		return mongo.getCollection("connectors").find(new Document("_id", key)).first();
	}

	private List<String> secretIds() {
		return mongo.getCollection(TENANT_SECRETS).distinct("_id", String.class).into(new ArrayList<>());
	}

}
