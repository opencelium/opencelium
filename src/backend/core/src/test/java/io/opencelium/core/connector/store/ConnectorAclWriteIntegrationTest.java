package io.opencelium.core.connector.store;

import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * A share of a connector writes the ACL entries only while the stored list is the list that its access check read.
 * When another write changes the list between the read and the write, the share reads the list again and examines the
 * access of the sender again: a sender whose entry another admin removed gets the status code 404 with
 * {@code connector-not-found}, a sender whose entry another admin lowered below {@code admin} gets 403 with
 * {@code access-denied}, and core keeps the entry of neither share. When the other write adds an entry and the sender
 * keeps {@code admin}, the share writes again on the new list, so that core keeps both entries. The tests make the
 * other write without a timing race: the repository is the real one, and a spy changes the stored list directly before
 * the first write of the share.
 * <p>
 * A connector document without the field of the ACL entries also gets the entry of a share.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorAclWriteIntegrationTest {

	private static final String COLLECTION = "connectors";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorAclWriteIntegrationTest.class, () -> dataDir);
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

	@Test
	void shareGivesConnectorNotFoundAndWritesNothingWhenAnotherWriteRemovesTheEntryOfTheSenderBeforeTheWrite() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser ben = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		UserDocument carl = storeUser();
		String key = makeAConnector(owner);
		assertShared(owner, key, usernameOf(ben), "admin");
		beforeTheFirstWrite(() -> storedAcl(key, new Document("$pull",
				new Document("acl", new Document("userId", ben.userId())))));

		MvcTestResult share = ConnectorRequests.share(mvc, ben.sessionJwt(), key,
				InvokerRequests.shareBody(carl.username(), "view"));

		LoginRequests.assertProblem(share, HttpStatus.NOT_FOUND, "connector-not-found");
		verify(repository, times(1)).replaceAcl(anyString(), anyString(), anyList(), anyList());
		assertThat(entriesOf(owner, key)).as("the ACL entries after the share").isEmpty();
	}

	@Test
	void shareGivesAccessDeniedAndWritesNothingWhenAnotherWriteLowersTheEntryOfTheSenderBeforeTheWrite() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser ben = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		UserDocument carl = storeUser();
		String key = makeAConnector(owner);
		assertShared(owner, key, usernameOf(ben), "admin");
		beforeTheFirstWrite(() -> storedAcl(key, new Document("$set", new Document("acl",
				List.of(new Document("kind", "user").append("userId", ben.userId()).append("level", "execute"))))));

		MvcTestResult share = ConnectorRequests.share(mvc, ben.sessionJwt(), key,
				InvokerRequests.shareBody(carl.username(), "view"));

		LoginRequests.assertProblem(share, HttpStatus.FORBIDDEN, "access-denied");
		verify(repository, times(1)).replaceAcl(anyString(), anyString(), anyList(), anyList());
		assertThat(entriesOf(owner, key)).as("the ACL entries after the share")
			.containsExactly(Map.of("user", usernameOf(ben), "level", "execute"));
	}

	/**
	 * The first write of the share finds a list that is not the list of its read, so it changes nothing, and the next
	 * write of the share adds its entry to the list with the entry of the other write.
	 */
	@Test
	void shareKeepsTheEntryOfTheOtherWriteAndSetsTheNewEntryWhenAnotherWriteAddsAnEntryBeforeTheWrite() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser ben = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		UserDocument carl = storeUser();
		UserDocument dora = storeUser();
		String key = makeAConnector(owner);
		assertShared(owner, key, usernameOf(ben), "admin");
		beforeTheFirstWrite(() -> storedAcl(key, new Document("$push", new Document("acl",
				new Document("kind", "user").append("userId", dora.id()).append("level", "view")))));

		MvcTestResult share = ConnectorRequests.share(mvc, ben.sessionJwt(), key,
				InvokerRequests.shareBody(carl.username(), "execute"));

		assertThat(share).as("the share").hasStatusOk();
		verify(repository, times(2)).replaceAcl(anyString(), anyString(), anyList(), anyList());
		assertThat(entriesOf(owner, key)).as("the ACL entries after the share")
			.containsExactlyInAnyOrder(Map.of("user", usernameOf(ben), "level", "admin"),
					Map.of("user", dora.username(), "level", "view"),
					Map.of("user", carl.username(), "level", "execute"));
	}

	@Test
	void shareSetsTheEntryWhenTheConnectorDocumentHasNoFieldForTheAclEntries() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		UserDocument carl = storeUser();
		String key = makeAConnector(owner);
		storedAcl(key, new Document("$unset", new Document("acl", "")));

		assertShared(owner, key, carl.username(), "execute");

		assertThat(entriesOf(owner, key)).as("the ACL entries after the share")
			.containsExactly(Map.of("user", carl.username(), "level", "execute"));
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
		}).given(repository).replaceAcl(anyString(), anyString(), anyList(), anyList());
	}

	/** Changes the stored connector with the plain template, as another request of the same tenant would change it. */
	private void storedAcl(String key, Document update) {
		long matched = mongo.getCollection(COLLECTION).updateOne(new Document("_id", key), update).getMatchedCount();
		assertThat(matched).as("the changed connector").isEqualTo(1L);
	}

	private void assertShared(LoggedInUser sender, String key, String user, String level) {
		assertThat(ConnectorRequests.share(mvc, sender.sessionJwt(), key, InvokerRequests.shareBody(user, level)))
			.as("the share with %s at %s", user, level).hasStatusOk();
	}

	/** The ACL entries of the read of the access by the owner, which must succeed. */
	private List<Map<String, Object>> entriesOf(LoggedInUser owner, String key) {
		MvcTestResult access = ConnectorRequests.readAccess(mvc, owner.sessionJwt(), key);
		assertThat(access).as("the read of the access").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(access), "$.entries");
	}

	/**
	 * Uploads {@link InvokerFiles#connectorExample()} for the owner, makes the connector {@code Desk Prod} with it and a
	 * value of the required protected item, and gives the connector key.
	 */
	private String makeAConnector(LoggedInUser owner) {
		String invokerKey = InvokerChanges.upload(mvc, owner, "connector-desk.xml", InvokerFiles.connectorExample());
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Desk Prod", invokerKey, Map.of("apiKey", "Key-" + UUID.randomUUID()))
			.toString()));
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
