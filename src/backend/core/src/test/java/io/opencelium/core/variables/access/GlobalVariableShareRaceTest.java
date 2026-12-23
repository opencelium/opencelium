package io.opencelium.core.variables.access;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.share.SharedResource;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.TenantTasks;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A share of a global variable at the same time as another write. 2 shares for 1 OpenCelium user give 1 ACL entry with
 * 1 of the 2 access levels, 2 shares for 2 OpenCelium users give 2 ACL entries, and a share and a change both stay.
 * Each of these requests gets the status code 200. Such a race shows only when the 2 requests meet in the database, so
 * each case repeats {@value #ROUNDS} times, each time on a new global variable.
 * <p>
 * A sender who loses the access level {@code admin} while the body of its share arrives gets the response of a request
 * without it, and core keeps nothing of the share. The write of the ACL entries examines the access level and the
 * stored list again, so a level or a list that changed after the read of the share gives no write. The 2 tests of the
 * write call it through the contract of the share, because no request reaches the moment between the read and the
 * write.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@Import(StepBeforeTheBody.class)
class GlobalVariableShareRaceTest {

	private static final int ROUNDS = 25;

	private static final String FIRST_ETAG = "\"1\"";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableShareRaceTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	SecretProvider secrets;

	@Autowired
	StepBeforeTheBody body;

	/** The resources with ACL entries of each feature. */
	@Autowired
	List<SharedResource> sharedResources;

	private StoredGlobalVariables storage;

	@BeforeEach
	void readTheDatabaseOfTheTest() {
		storage = new StoredGlobalVariables(mongo, tenantRunner, secrets);
	}

	@AfterEach
	void removeTheStep() {
		body.clear();
	}

	@Test
	void shareKeepsOneEntryForTheUserWhenTwoSharesForTheUserRunAtTheSameTime() throws Exception {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();

		for (int round = 1; round <= ROUNDS; round++) {
			String key = make(owner);

			List<MvcTestResult> shares = atTheSameTime(() -> share(owner, key, ben, "execute"),
					() -> share(owner, key, ben, "view"));

			assertEachSucceeded(shares, round);
			List<Map<String, Object>> entries = entriesOf(owner, key);
			assertThat(entries).as("the ACL entries after round %d", round).hasSize(1);
			assertThat(entries.getFirst()).as("the ACL entry after round %d", round)
				.containsEntry("user", usernameOf(ben));
			assertThat(entries.getFirst().get("level")).as("the access level after round %d", round)
				.isIn("execute", "view");
		}
	}

	@Test
	void shareKeepsAnEntryForEachUserWhenSharesForTwoUsersRunAtTheSameTime() throws Exception {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		LoggedInUser carl = logInAMember();

		for (int round = 1; round <= ROUNDS; round++) {
			String key = make(owner);

			List<MvcTestResult> shares = atTheSameTime(() -> share(owner, key, ben, "execute"),
					() -> share(owner, key, carl, "view"));

			assertEachSucceeded(shares, round);
			assertThat(entriesOf(owner, key)).as("the ACL entries after round %d", round)
				.containsExactlyInAnyOrder(Map.of("user", usernameOf(ben), "level", "execute"),
						Map.of("user", usernameOf(carl), "level", "view"));
		}
	}

	/** A share keeps the revision number, so it never refuses a change that has the revision number of the read. */
	@Test
	void shareAndChangeBothStayWhenTheyRunAtTheSameTime() throws Exception {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();

		for (int round = 1; round <= ROUNDS; round++) {
			String key = make(owner);

			List<MvcTestResult> results = atTheSameTime(() -> share(owner, key, ben, "execute"),
					() -> GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
							"{ \"value\": \"Sales\" }"));

			assertEachSucceeded(results, round);
			assertThat(entriesOf(owner, key)).as("the ACL entries after round %d", round)
				.containsExactly(Map.of("user", usernameOf(ben), "level", "execute"));
			assertThat(storage.variable(key)).as("the global variable after round %d", round)
				.containsEntry("value", "Sales")
				.containsEntry("revision", 2L);
		}
	}

	@Test
	void shareGivesNotFoundAndKeepsNothingWhenTheOwnerRemovesTheEntryOfTheSenderWhileTheBodyArrives() {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		LoggedInUser carl = logInAMember();
		String key = make(owner);
		storage.setEntries(key, StoredGlobalVariables.userEntry(ben, "admin"));
		body.set(() -> assertThat(share(owner, key, ben, "none")).as("the removal of the entry").hasStatusOk());

		MvcTestResult share = share(ben, key, carl, "admin");

		LoginRequests.assertProblem(share, HttpStatus.NOT_FOUND, "global-variable-not-found");
		assertThat(body.isWaiting()).as("the removal still waits for the body").isFalse();
		assertThat(storage.entriesOf(key)).as("the stored ACL entries").isEmpty();
	}

	@Test
	void shareGivesAccessDeniedAndKeepsNothingWhenTheOwnerLowersTheEntryOfTheSenderWhileTheBodyArrives() {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		LoggedInUser carl = logInAMember();
		String key = make(owner);
		storage.setEntries(key, StoredGlobalVariables.userEntry(ben, "admin"));
		body.set(() -> assertThat(share(owner, key, ben, "delete")).as("the lower entry").hasStatusOk());

		MvcTestResult share = share(ben, key, carl, "admin");

		LoginRequests.assertProblem(share, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(body.isWaiting()).as("the lower entry still waits for the body").isFalse();
		assertThat(storage.entriesOf(key)).as("the stored ACL entries")
			.containsExactly(StoredGlobalVariables.userEntry(ben, "delete"));
	}

	/** The list is the stored one, so only the access level of the sender refuses the write. */
	@Test
	void replaceAclChangesNothingWhenTheSenderHasNoAdminEntryAtTheWrite() {
		LoggedInUser ben = logInAMember();
		String key = make(logInAMember());
		storage.setEntries(key, StoredGlobalVariables.userEntry(ben, "delete"));
		List<Document> stored = storage.entriesOf(key);

		boolean replaced = replaceAcl(ben, key, stored, StoredGlobalVariables.userEntry(ben, "admin"));

		assertThat(replaced).as("the write replaced the ACL entries").isFalse();
		assertThat(storage.entriesOf(key)).as("the stored ACL entries").isEqualTo(stored);
	}

	/** The sender has {@code admin}, so only the ACL entry that another write added refuses the write. */
	@Test
	void replaceAclChangesNothingWhenAnotherWriteChangedTheEntriesAfterTheRead() {
		LoggedInUser ben = logInAMember();
		LoggedInUser carl = logInAMember();
		String key = make(logInAMember());
		Document ofBen = StoredGlobalVariables.userEntry(ben, "admin");
		Document ofCarl = StoredGlobalVariables.userEntry(carl, "view");
		storage.setEntries(key, ofBen, ofCarl);

		boolean replaced = replaceAcl(ben, key, List.of(ofBen), ofBen, StoredGlobalVariables.everyoneEntry("view"));

		assertThat(replaced).as("the write replaced the ACL entries").isFalse();
		assertThat(storage.entriesOf(key)).as("the stored ACL entries").containsExactly(ofBen, ofCarl);
	}

	/** The write of the ACL entries of a global variable by the sender, in the self-host tenant. */
	private boolean replaceAcl(LoggedInUser sender, String key, List<Document> expected, Document... entries) {
		List<SharedResource> variables = sharedResources.stream()
			.filter(resource -> "global variable".equals(resource.noun()))
			.toList();
		assertThat(variables).as("the implementation of the contract of the share for the global variables").hasSize(1);
		var principal = new UserPrincipal(sender.userId(), TenantId.SELF_HOST, "session-1", Set.of());
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> variables.getFirst().replaceAcl(principal, key, expected, List.of(entries)));
	}

	private MvcTestResult share(LoggedInUser sender, String key, LoggedInUser user, String level) {
		return GlobalVariableRequests.share(mvc, sender.sessionJwt(), key,
				InvokerRequests.shareBody(usernameOf(user), level));
	}

	private static void assertEachSucceeded(List<MvcTestResult> results, int round) {
		for (MvcTestResult result : results) {
			assertThat(result).as("a request of round %d", round).hasStatusOk();
		}
	}

	/** Sends the 2 requests at the same time, and gives their responses in the same order. */
	private static List<MvcTestResult> atTheSameTime(Callable<MvcTestResult> first, Callable<MvcTestResult> second)
			throws Exception {
		CyclicBarrier together = new CyclicBarrier(2);
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<MvcTestResult> ofTheFirst = threads.submit(afterTheOther(together, first));
			Future<MvcTestResult> ofTheSecond = threads.submit(afterTheOther(together, second));
			return List.of(ofTheFirst.get(60, TimeUnit.SECONDS), ofTheSecond.get(60, TimeUnit.SECONDS));
		}
	}

	/** The request, which starts only when the other thread is at the barrier too. */
	private static Callable<MvcTestResult> afterTheOther(CyclicBarrier together, Callable<MvcTestResult> request) {
		return () -> {
			together.await(30, TimeUnit.SECONDS);
			return request.call();
		};
	}

	/** The ACL entries of the read of the access by the owner, which must succeed. */
	private List<Map<String, Object>> entriesOf(LoggedInUser owner, String key) {
		MvcTestResult access = GlobalVariableRequests.readAccess(mvc, owner.sessionJwt(), key);
		assertThat(access).as("the read of the access").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(access), "$.entries");
	}

	private LoggedInUser logInAMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Makes a global variable with the value {@code Support} and without an ACL entry, and gives its key. */
	private String make(LoggedInUser owner) {
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(GlobalVariableRequests.aName(), "\"Support\"").toString()));
	}

	private String usernameOf(LoggedInUser user) {
		return LoginRequests.usernameOf(mongo, user);
	}

}
