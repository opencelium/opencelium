package io.opencelium.core.invoker.store;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.bson.Document;
import org.json.JSONException;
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
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.user.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * A change and a delete of an invoker by an OpenCelium user with an ACL entry write with the access condition, so that
 * an ACL entry that another write removes after the examination of the access gives no write: the change and the
 * delete get the response of an invoker key that no invoker has, and the stored invoker stays as it was. A full change
 * examines the access again after it read the body, so that an ACL entry that another write lowers to {@code view}
 * while the body arrives gets the status code 403 with {@code access-denied}, and core keeps nothing. The tests make
 * the other write without a timing race: the repository is the real one, and a spy changes the stored ACL entries at
 * the step of the request that the test names. The OpenCelium users of the tests have no role.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class SharedInvokerWriteRaceIntegrationTest {

	private static final String COLLECTION = "invokers";

	private static final String NEW_DESCRIPTION = "The tickets of the help desk.";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SharedInvokerWriteRaceIntegrationTest.class, () -> dataDir);
	}

	@MockitoSpyBean
	InvokerRepository repository;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void patchGivesInvokerNotFoundAndChangesNothingWhenAnotherWriteRemovesTheEntryOfTheSenderBeforeTheWrite()
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, "edit");
		InvokerChanges.Read read = InvokerChanges.read(mvc, user, key);
		clearInvocations(repository);
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(invocation -> {
			if (done.compareAndSet(false, true)) {
				removeEntryOf(key, user);
			}
			return invocation.callRealMethod();
		}).given(repository).replaceWithAccess(anyString(), anyString(), anyLong(), anyString(), anyString(), any());

		MvcTestResult change = InvokerRequests.patch(mvc, user.sessionJwt(), key, read.etag(),
				"{\"description\": \"" + NEW_DESCRIPTION + "\"}");

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "invoker-not-found");
		verify(repository, times(1)).replaceWithAccess(anyString(), anyString(), anyLong(), anyString(), anyString(),
				any());
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	@Test
	void deleteGivesInvokerNotFoundAndDeletesNothingWhenAnotherWriteRemovesTheEntryOfTheSenderBeforeTheWrite() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, "delete");
		clearInvocations(repository);
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(invocation -> {
			if (done.compareAndSet(false, true)) {
				removeEntryOf(key, user);
			}
			return invocation.callRealMethod();
		}).given(repository).deleteWithAccessByKeys(anyString(), anyCollection());

		MvcTestResult delete = InvokerRequests.delete(mvc, user.sessionJwt(), key);

		LoginRequests.assertProblem(delete, HttpStatus.NOT_FOUND, "invoker-not-found");
		verify(repository, times(1)).deleteWithAccessByKeys(anyString(), anyCollection());
		assertThat(InvokerRequests.read(mvc, owner.sessionJwt(), key)).as("the read of the owner").hasStatusOk();
		assertThat(mongo.getCollection(COLLECTION).countDocuments(new Document("_id", key)))
			.as("the stored documents of the invoker").isEqualTo(1L);
	}

	/**
	 * The entry of the sender drops to {@code view} after the first read of the access, before core reads the body:
	 * the change examines the access again with the body read, so that a body that arrives late never keeps a change
	 * that the access level of the sender no longer permits.
	 */
	@Test
	void changeGivesAccessDeniedAndChangesNothingWhenAnotherWriteLowersTheEntryOfTheSenderToViewBeforeTheBodyIsRead()
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, "edit");
		InvokerChanges.Read read = InvokerChanges.read(mvc, user, key);
		clearInvocations(repository);
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(invocation -> {
			Object first = invocation.callRealMethod();
			if (done.compareAndSet(false, true)) {
				lowerEntryToView(key, user);
			}
			return first;
		}).given(repository).findAccessRevisionByKey(anyString(), anyString());

		MvcTestResult change = InvokerRequests.change(mvc, user.sessionJwt(), key, read.etag(),
				InvokerChanges.withDescription(read.body(), NEW_DESCRIPTION));

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/** Removes the ACL entry of the OpenCelium user with the plain template, as another request would remove it. */
	private void removeEntryOf(String key, LoggedInUser user) {
		storedAcl(key, new Document("$pull", new Document("acl", new Document("userId", user.userId()))));
	}

	/** Sets the ACL entries to 1 entry {@code view} for the OpenCelium user, as another request of the owner would. */
	private void lowerEntryToView(String key, LoggedInUser user) {
		storedAcl(key, new Document("$set", new Document("acl",
				List.of(new Document("kind", "user").append("userId", user.userId()).append("level", "view")))));
	}

	private void storedAcl(String key, Document update) {
		long matched = mongo.getCollection(COLLECTION).updateOne(new Document("_id", key), update).getMatchedCount();
		assertThat(matched).as("the changed invoker").isEqualTo(1L);
	}

	/** A share by the owner with the username of the OpenCelium user, which must succeed. */
	private void assertShared(LoggedInUser owner, String key, LoggedInUser user, String level) {
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareBody(usernameOf(user), level)))
			.as("the share with the level %s", level)
			.hasStatusOk();
	}

	private LoggedInUser logInANewUser() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** The username of the OpenCelium user as the database holds it now, read without the tenant limit. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

}
