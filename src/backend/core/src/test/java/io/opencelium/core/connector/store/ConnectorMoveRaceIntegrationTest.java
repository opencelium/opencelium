package io.opencelium.core.connector.store;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.willAnswer;

/**
 * A change of the values that examined the kept credentials for the old owner keeps nothing when the connector moves to
 * a new owner before the write. The move keeps the revision number, and an ACL entry for each OpenCelium user still
 * gives the old owner the access level {@code edit}, so only the owner in the condition of the write refuses the change.
 * The response has the status code 412 with {@code revision-mismatch}, and the new owner reads the connector as it was
 * and still needs each kept credential for a change of a value. The test makes the move without a timing race: the
 * repository is the real one, and a spy moves the connector directly before the write of the change.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorMoveRaceIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String TEAM_RED = "{\"values\": {\"team\": \"red\"}}";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorMoveRaceIntegrationTest.class, () -> dataDir);
	}

	@MockitoSpyBean
	ConnectorRepository repository;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void changeValuesGivesRevisionMismatchAndKeepsNothingWhenTheConnectorMovesBeforeTheWriteOfTheOldOwner() {
		LoggedInUser oldOwner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser newOwner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, oldOwner, "connector-desk.xml", InvokerFiles.connectorExample());
		assertThat(InvokerRequests.share(mvc, oldOwner.sessionJwt(), invokerKey,
				InvokerRequests.shareWithEveryoneBody("view")))
			.as("the share of the invoker").hasStatusOk();
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, oldOwner.sessionJwt(), ConnectorRequests
			.body("Desk Prod", invokerKey, Map.of("apiKey", "Key-" + UUID.randomUUID(), "team", "blue"))
			.toString()));
		assertThat(ConnectorRequests.share(mvc, oldOwner.sessionJwt(), key,
				InvokerRequests.shareWithEveryoneBody("edit")))
			.as("the share of the connector").hasStatusOk();
		moveBeforeTheFirstWrite(key, oldOwner, newOwner);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, oldOwner.sessionJwt(), key, FIRST_ETAG, TEAM_RED);

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		MvcTestResult read = ConnectorRequests.read(mvc, newOwner.sessionJwt(), key);
		assertThat(read).as("the read of the new owner").hasStatusOk().hasHeader("ETag", FIRST_ETAG);
		assertThat(JsonPath.<String>read(LoginRequests.bodyOf(read), "$.values.team")).as("the value of team")
			.isEqualTo("blue");
		LoginRequests.assertProblem(
				ConnectorRequests.changeValues(mvc, newOwner.sessionJwt(), key, FIRST_ETAG, TEAM_RED),
				HttpStatus.BAD_REQUEST, "invalid-connector");
	}

	/** Moves the connector to the new owner once, directly before the first write of a change of the values. */
	private void moveBeforeTheFirstWrite(String key, LoggedInUser oldOwner, LoggedInUser newOwner) {
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(invocation -> {
			if (done.compareAndSet(false, true)) {
				assertThat(repository.moveToOwner(key, oldOwner.userId(), newOwner.userId())).as("the connector moved")
					.isTrue();
			}
			return invocation.callRealMethod();
		}).given(repository)
			.updateValues(anyString(), anyString(), anyLong(), anyList(), anyBoolean(), anyList(), any(), anyString(),
					anyBoolean());
	}

}
