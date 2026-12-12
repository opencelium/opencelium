package io.opencelium.core.invoker.store;

import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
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

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * A share writes the ACL entries only while the stored list is the list that its access check read. When another
 * write changes the list between the read and the write, the share reads the list again and examines the access of
 * the sender again: a sender whose entry another admin removed gets the status code 404, a sender whose entry another
 * admin lowered below {@code admin} gets 403, and core keeps the entry of neither share. The tests make the other
 * write without a timing race: the repository is the real one, and a spy changes the stored list directly before the
 * first write of the share.
 * <p>
 * An invoker document without the field of the ACL entries also gets the entry of a share.
 * <p>
 * The set of the ACL entry for each OpenCelium user of the tenant refuses the access level {@code admin} with an
 * {@code IllegalArgumentException} before it reads or writes anything, so that no caller of the service gives an
 * entry for each OpenCelium user the access to the ACL entries.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerAclWriteIntegrationTest {

	private static final String COLLECTION = "invokers";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerAclWriteIntegrationTest.class, () -> dataDir);
	}

	@MockitoSpyBean
	InvokerRepository repository;

	@Autowired
	InvokerService invokers;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void shareGivesInvokerNotFoundAndWritesNothingWhenAnotherWriteRemovesTheEntryOfTheSenderBeforeTheWrite() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser ben = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		UserDocument carl = storeUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, usernameOf(ben), "admin");
		beforeTheFirstWrite(() -> storedAcl(key, new Document("$pull",
				new Document("acl", new Document("userId", ben.userId())))));

		MvcTestResult share = InvokerRequests.share(mvc, ben.sessionJwt(), key,
				InvokerRequests.shareBody(carl.username(), "view"));

		LoginRequests.assertProblem(share, HttpStatus.NOT_FOUND, "invoker-not-found");
		verify(repository, times(1)).replaceAcl(anyString(), anyList(), anyList());
		assertThat(entriesOf(owner, key)).as("the ACL entries after the share").isEmpty();
	}

	@Test
	void shareGivesAccessDeniedAndWritesNothingWhenAnotherWriteLowersTheEntryOfTheSenderBeforeTheWrite() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser ben = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		UserDocument carl = storeUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, usernameOf(ben), "admin");
		beforeTheFirstWrite(() -> storedAcl(key, new Document("$set", new Document("acl",
				List.of(new Document("kind", "user").append("userId", ben.userId()).append("level", "edit"))))));

		MvcTestResult share = InvokerRequests.share(mvc, ben.sessionJwt(), key,
				InvokerRequests.shareBody(carl.username(), "view"));

		LoginRequests.assertProblem(share, HttpStatus.FORBIDDEN, "access-denied");
		verify(repository, times(1)).replaceAcl(anyString(), anyList(), anyList());
		assertThat(entriesOf(owner, key)).as("the ACL entries after the share")
			.containsExactly(Map.of("user", usernameOf(ben), "level", "edit"));
	}

	@Test
	void shareSetsTheEntryWhenTheInvokerDocumentHasNoFieldForTheAclEntries() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		UserDocument carl = storeUser();
		String key = uploadAnInvoker(owner);
		storedAcl(key, new Document("$unset", new Document("acl", "")));

		assertShared(owner, key, carl.username(), "view");

		assertThat(entriesOf(owner, key)).as("the ACL entries after the share")
			.containsExactly(Map.of("user", carl.username(), "level", "view"));
	}

	@Test
	void setEveryoneEntryThrowsIllegalArgumentExceptionAndChangesNothingWhenTheLevelIsAdmin() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser ben = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, usernameOf(ben), "view");
		List<Map<String, Object>> before = entriesOf(owner, key);
		UserPrincipal sender = new UserPrincipal(owner.userId(), TenantId.SELF_HOST, "session-1", Set.of());
		clearInvocations(repository);

		tenantRunner.run(TenantId.SELF_HOST,
				() -> assertThatThrownBy(() -> invokers.setEveryoneEntry(sender, key, AccessLevel.ADMIN))
					.as("the set of the entry for each OpenCelium user with admin")
					.isExactlyInstanceOf(IllegalArgumentException.class));

		verifyNoInteractions(repository);
		assertThat(entriesOf(owner, key)).as("the ACL entries after the refused set").isEqualTo(before);
	}

	/**
	 * Runs the other write once, directly before the first write of the ACL entries of the next share, and forgets the
	 * writes before, so that a test counts only the writes of the next share.
	 */
	private void beforeTheFirstWrite(Runnable otherWrite) {
		clearInvocations(repository);
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(invocation -> {
			if (done.compareAndSet(false, true)) {
				otherWrite.run();
			}
			return invocation.callRealMethod();
		}).given(repository).replaceAcl(anyString(), anyList(), anyList());
	}

	/** Changes the stored invoker with the plain template, as another request of the same tenant would change it. */
	private void storedAcl(String key, Document update) {
		long matched = mongo.getCollection(COLLECTION).updateOne(new Document("_id", key), update).getMatchedCount();
		assertThat(matched).as("the changed invoker").isEqualTo(1L);
	}

	private void assertShared(LoggedInUser sender, String key, String user, String level) {
		assertThat(InvokerRequests.share(mvc, sender.sessionJwt(), key, InvokerRequests.shareBody(user, level)))
			.as("the share with %s at %s", user, level).hasStatusOk();
	}

	/** The ACL entries of the read of the access by the owner, which must succeed. */
	private List<Map<String, Object>> entriesOf(LoggedInUser owner, String key) {
		MvcTestResult access = InvokerRequests.readAccess(mvc, owner.sessionJwt(), key);
		assertThat(access).as("the read of the access").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(access), "$.entries");
	}

	/** Uploads the example invoker file for the owner and gives the invoker key of the new invoker. */
	private String uploadAnInvoker(LoggedInUser owner) {
		return InvokerRequests.keysOf(InvokerRequests.upload(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()))).get(0);
	}

	/** The username of the OpenCelium user as the database holds it now, read without the tenant limit. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	/** Stores an OpenCelium user of the self-host tenant without a role, with a username that no other test uses. */
	private UserDocument storeUser() {
		return UserFixture.aUserWithoutPassword("user" + HexFormat.of().toHexDigits(ThreadLocalRandom.current()
			.nextLong())).storeIn(tenantRunner, documents);
	}

}
