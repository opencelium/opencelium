package io.opencelium.core.connector.store;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.stubbing.Answer;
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
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WithoutBackgroundWork;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willAnswer;

/// Another write comes between the examination of a connector and its update. The spy on the document access makes the
/// other write directly before or after the update, so no test depends on a timing.
@MongoIntegrationTest
@AutoConfigureMockMvc
@WithoutBackgroundWork
class AcceptAddressesRaceIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String OLD_URL = "https://desk.example.com";

	private static final String NEW_URL = "https://desk.example.org";

	private static final String OLD_ADDRESS = "https://desk.example.com:443";

	private static final String NEW_ADDRESS = "https://desk.example.org:443";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, AcceptAddressesRaceIntegrationTest.class, () -> dataDir);
	}

	@MockitoSpyBean
	TenantDocuments documents;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	private final String name = GlobalVariableRequests.aName();

	private LoggedInUser owner;

	private String invoker;

	private String variable;

	@BeforeEach
	void aGlobalVariableAndAnInvoker() {
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		invoker = InvokerChanges.upload(mvc, owner, "status-desk.xml",
				InvokerFiles.statusDesk("{url}/status", true, ""));
		variable = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"" + OLD_URL + "\"").toString()));
	}

	@Test
	void changeAcceptsTheNewAddressAtTheSecondUpdateWhenTheConnectorGetsANewNameBeforeTheFirstOne() {
		String connector = makeConnector("Desk Prod");
		AtomicInteger updates = beforeEachUpdate(update -> {
			if (update == 1) {
				assertThat(ConnectorRequests.changeFields(mvc, owner.sessionJwt(), connector, FIRST_ETAG,
						"{\"name\": \"Desk Test\"}"))
					.as("the other change").hasStatusOk();
			}
		});

		MvcTestResult change = accept();

		assertThat(updates).as("the updates of the connector").hasValue(2);
		GlobalVariableRequests.assertWaiting(change, Map.of(), 0);
		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), connector);
		assertThat(ConnectorRequests.addressesOf(read)).as("the accepted addresses").containsExactly(NEW_ADDRESS);
		assertThat(ConnectorRequests.etagOf(read)).as("the revision number").isEqualTo("\"3\"");
		assertThat(JsonPath.<String>read(LoginRequests.bodyOf(read), "$.name")).as("the connector name")
			.isEqualTo("Desk Test");
	}

	@Test
	void changeKeepsTheAddressOfTheOtherChangeWhenTheOwnerRemovesTheReferenceBeforeTheUpdate() {
		String connector = makeConnector("Desk Prod");
		AtomicInteger updates = beforeEachUpdate(update -> {
			if (update == 1) {
				assertThat(ConnectorRequests.changeValues(mvc, owner.sessionJwt(), connector, FIRST_ETAG,
						"{\"values\": {\"url\": \"https://files.example.com\"}, \"acceptAddresses\": true}"))
					.as("the other change").hasStatusOk();
			}
		});

		MvcTestResult change = accept();

		assertThat(updates).as("the updates of the connector").hasValue(1);
		GlobalVariableRequests.assertWaiting(change, Map.of(), 0);
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly("https://files.example.com:443");
	}

	@Test
	void changeLeavesTheConnectorWaitingWhenItGetsANewRevisionNumberBeforeEachOfTheTwoUpdates() {
		String connector = makeConnector("Desk Prod");
		AtomicInteger updates = beforeEachUpdate(
				update -> StoredConnectors.setField(mongo, connector, "revision", 10L + update));

		MvcTestResult change = accept();

		assertThat(updates).as("the updates of the connector").hasValue(2);
		GlobalVariableRequests.assertWaiting(change, Map.of(connector, "Desk Prod"), 0);
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(OLD_ADDRESS);
	}

	/// The test sets only the owner, without the move mark of a real move, so that the condition on the owner is alone.
	@Test
	void changeLeavesTheConnectorWaitingWhenItGetsANewOwnerBeforeTheUpdate() {
		String connector = makeConnector("Desk Prod");
		LoggedInUser newOwner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		GlobalVariableRequests.shareWith(mvc, mongo, owner, newOwner, "execute", variable);
		AtomicInteger updates = beforeEachUpdate(update -> {
			if (update == 1) {
				StoredConnectors.setField(mongo, connector, "owner", newOwner.userId());
			}
		});

		MvcTestResult change = accept();

		assertThat(updates).as("the updates of the connector").hasPositiveValue();
		GlobalVariableRequests.assertWaiting(change, Map.of(), 1);
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(OLD_ADDRESS);
	}

	@Test
	void changeLeavesTheConnectorWaitingWhenItGetsAMoveMarkBeforeTheUpdate() {
		String connector = makeConnector("Desk Prod");
		AtomicInteger updates = beforeEachUpdate(update -> {
			if (update == 1) {
				StoredConnectors.setField(mongo, connector, "moveMark", true);
			}
		});

		MvcTestResult change = accept();

		assertThat(updates).as("the updates of the connector").hasPositiveValue();
		GlobalVariableRequests.assertWaiting(change, Map.of(connector, "Desk Prod"), 0);
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(OLD_ADDRESS);
	}

	@Test
	void changeGivesAccessDeniedAndKeepsTheNewValueAndTheFirstUpdateWhenTheSenderIsLockedAfterThatUpdate() {
		String first = makeConnector("Desk Prod");
		String second = makeConnector("Desk Test");
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		AtomicInteger updates = afterTheFirstUpdate(() -> assertThat(
				UserRequests.change(mvc, defaultAdmin, owner.userId(), "{\"locked\": true}"))
			.as("the lock of the sender").hasStatusOk());

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable, FIRST_ETAG,
				GlobalVariableRequests.acceptingChange(NEW_URL));

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(updates).as("the updates of the connectors").hasValue(1);
		assertThat(GlobalVariableRequests.valueOf(GlobalVariableRequests.read(mvc, defaultAdmin, variable)).asString())
			.as("the stored value").isEqualTo(NEW_URL);
		assertThat(List.of(StoredConnectors.addressesOf(mongo, first), StoredConnectors.addressesOf(mongo, second)))
			.as("the accepted addresses of the 2 connectors")
			.containsExactlyInAnyOrder(List.of(OLD_ADDRESS), List.of(NEW_ADDRESS));
	}

	private MvcTestResult accept() {
		return GlobalVariableRequests.changeTextAndAcceptAddresses(mvc, owner.sessionJwt(), variable, NEW_URL);
	}

	private AtomicInteger beforeEachUpdate(IntConsumer otherWrite) {
		return onEachUpdateOfThisThread((update, realUpdate) -> {
			onAnotherThread(() -> otherWrite.accept(update));
			return realUpdate.call();
		});
	}

	private AtomicInteger afterTheFirstUpdate(Runnable otherWrite) {
		return onEachUpdateOfThisThread((update, realUpdate) -> {
			Object result = realUpdate.call();
			if (update == 1) {
				onAnotherThread(otherWrite);
			}
			return result;
		});
	}

	/// The other write runs on another thread, so that the login of the change stays as it is. The spy does not count
	/// the updates of that thread.
	private AtomicInteger onEachUpdateOfThisThread(UpdateStep step) {
		Thread sender = Thread.currentThread();
		AtomicInteger updates = new AtomicInteger();
		Answer<Object> answer = invocation -> Thread.currentThread() == sender
				? step.run(updates.incrementAndGet(), invocation::callRealMethod) : invocation.callRealMethod();
		willAnswer(answer).given(documents).update(eq(ConnectorDocument.class), any(), any());
		willAnswer(answer).given(documents).findAndModify(eq(ConnectorDocument.class), any(), any());
		return updates;
	}

	private static void onAnotherThread(Runnable write) {
		CompletableFuture.runAsync(write).join();
	}

	private String makeConnector(String connectorName) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body(connectorName, invoker,
						Map.of("url", "{#global." + name + "}", "apiKey", "Key-" + UUID.randomUUID()))
					.toString()));
	}

	private interface UpdateStep {

		Object run(int update, RealUpdate realUpdate) throws Throwable;

	}

	private interface RealUpdate {

		Object call() throws Throwable;

	}

}
