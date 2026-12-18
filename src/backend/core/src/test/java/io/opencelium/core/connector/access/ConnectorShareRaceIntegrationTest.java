package io.opencelium.core.connector.access;

import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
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
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 2 shares of 1 connector that run at the same time keep the rule of 1 ACL entry or less for each OpenCelium user, and
 * neither loses the other. 2 shares for 1 OpenCelium user without an ACL entry, each with another access level, give 1
 * ACL entry with 1 of the 2 access levels. 2 shares for 2 OpenCelium users give 2 ACL entries. Each share gets the
 * status code 200.
 * <p>
 * A race shows only when the 2 requests meet in the database, so each case repeats {@value #ROUNDS} times, each round
 * on a new connector without ACL entries. The 2 requests of a round wait at a barrier and start together.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorShareRaceIntegrationTest {

	private static final int ROUNDS = 25;

	/** The longest wait of a request at the barrier and for its response. */
	private static final long TIMEOUT_SECONDS = 30;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorShareRaceIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void shareKeepsOneEntryForTheUserWhenTwoSharesForTheUserRunAtTheSameTime() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = uploadTheConnectorInvoker(owner);
		UserDocument ben = storeUser();

		for (int round = 1; round <= ROUNDS; round++) {
			String key = makeAConnector(owner, invokerKey, round);

			List<MvcTestResult> shares = atTheSameTime(owner, key, InvokerRequests.shareBody(ben.username(), "execute"),
					InvokerRequests.shareBody(ben.username(), "view"));

			for (MvcTestResult share : shares) {
				assertThat(share).as("a share of round %d", round).hasStatusOk();
			}
			List<Map<String, Object>> entries = entriesOf(owner, key);
			assertThat(entries).as("the ACL entries after round %d", round).hasSize(1);
			assertThat(entries.get(0)).as("the ACL entry after round %d", round).containsEntry("user", ben.username());
			assertThat(entries.get(0).get("level")).as("the access level after round %d", round)
				.isIn("execute", "view");
		}
	}

	@Test
	void shareKeepsAnEntryForEachUserWhenSharesForTwoUsersRunAtTheSameTime() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = uploadTheConnectorInvoker(owner);
		UserDocument ben = storeUser();
		UserDocument carl = storeUser();

		for (int round = 1; round <= ROUNDS; round++) {
			String key = makeAConnector(owner, invokerKey, round);

			List<MvcTestResult> shares = atTheSameTime(owner, key, InvokerRequests.shareBody(ben.username(), "execute"),
					InvokerRequests.shareBody(carl.username(), "view"));

			for (MvcTestResult share : shares) {
				assertThat(share).as("a share of round %d", round).hasStatusOk();
			}
			assertThat(entriesOf(owner, key)).as("the ACL entries after round %d", round)
				.containsExactlyInAnyOrder(Map.of("user", ben.username(), "level", "execute"),
						Map.of("user", carl.username(), "level", "view"));
		}
	}

	/**
	 * Sends the 2 shares on 2 threads that start together at a barrier, and gives the 2 responses. A request that does
	 * not end in time fails the case, and the threads are interrupted, so that the case ends.
	 */
	private List<MvcTestResult> atTheSameTime(LoggedInUser sender, String key, String firstBody, String secondBody)
			throws Exception {
		ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
		try {
			var together = new CyclicBarrier(2);
			Future<MvcTestResult> first = threads.submit(shareAfter(together, sender, key, firstBody));
			Future<MvcTestResult> second = threads.submit(shareAfter(together, sender, key, secondBody));
			return List.of(first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS), second.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
		}
		finally {
			threads.shutdownNow();
		}
	}

	private Callable<MvcTestResult> shareAfter(CyclicBarrier together, LoggedInUser sender, String key, String body) {
		return () -> {
			together.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
			return ConnectorRequests.share(mvc, sender.sessionJwt(), key, body);
		};
	}

	/** The ACL entries of the read of the access by the owner, which must succeed. */
	private List<Map<String, Object>> entriesOf(LoggedInUser owner, String key) {
		MvcTestResult access = ConnectorRequests.readAccess(mvc, owner.sessionJwt(), key);
		assertThat(access).as("the read of the access").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(access), "$.entries");
	}

	/** Uploads {@link InvokerFiles#connectorExample()} for the owner and gives the invoker key. */
	private String uploadTheConnectorInvoker(LoggedInUser owner) {
		return InvokerChanges.upload(mvc, owner, "connector-desk.xml", InvokerFiles.connectorExample());
	}

	/**
	 * Makes a connector of the owner with the invoker and a value of the required protected item, and gives its key.
	 * The connector name has the number of the round, because the connector names of 1 owner differ.
	 */
	private String makeAConnector(LoggedInUser owner, String invokerKey, int round) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Desk " + round, invokerKey, Map.of("apiKey", "Key-" + UUID.randomUUID()))
			.toString()));
	}

	/** Stores an OpenCelium user of the self-host tenant without a role, with a username that no other case uses. */
	private UserDocument storeUser() {
		return UserFixture.aUserWithoutPassword("user" + HexFormat.of().toHexDigits(ThreadLocalRandom.current()
			.nextLong())).storeIn(tenantRunner, documents);
	}

}
