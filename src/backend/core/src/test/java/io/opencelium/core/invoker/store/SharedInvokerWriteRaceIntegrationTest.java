package io.opencelium.core.invoker.store;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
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
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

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
 * while the body arrives gets the status code 403 with {@code access-denied}, and core keeps nothing. The write itself
 * also needs the access level of the operation: an entry that another write lowers below {@code edit} or below
 * {@code delete} after the examination gives no write, and a change and a delete of 1 invoker get the status code 403
 * with {@code access-denied}. A sender that is locked after the examination gets the same response, also as the owner of
 * the invoker that an upload replaces. The tests make the other write without a timing race: the repository is the real
 * one, and a spy changes the stored ACL entries or locks the sender at the step of the request that the test names. The
 * OpenCelium users of the tests have the role {@code MEMBER}.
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
				setEntryOf(key, user, "view");
			}
			return first;
		}).given(repository).findAccessRevisionByKey(anyString(), anyString());

		MvcTestResult change = InvokerRequests.change(mvc, user.sessionJwt(), key, read.etag(),
				InvokerChanges.withDescription(read.body(), NEW_DESCRIPTION));

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	@Test
	void patchGivesAccessDeniedAndChangesNothingWhenAnotherWriteLowersTheEntryOfTheSenderToViewBeforeTheWrite()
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
				setEntryOf(key, user, "view");
			}
			return invocation.callRealMethod();
		}).given(repository).replaceWithAccess(anyString(), anyString(), anyLong(), anyString(), anyString(), any());

		MvcTestResult change = InvokerRequests.patch(mvc, user.sessionJwt(), key, read.etag(),
				"{\"description\": \"" + NEW_DESCRIPTION + "\"}");

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		verify(repository, times(1)).replaceWithAccess(anyString(), anyString(), anyLong(), anyString(), anyString(),
				any());
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	@Test
	void deleteGivesAccessDeniedAndDeletesNothingWhenAnotherWriteLowersTheEntryOfTheSenderToEditBeforeTheWrite() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, "delete");
		clearInvocations(repository);
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(invocation -> {
			if (done.compareAndSet(false, true)) {
				setEntryOf(key, user, "edit");
			}
			return invocation.callRealMethod();
		}).given(repository).deleteWithAccessByKeys(anyString(), anyCollection());

		MvcTestResult delete = InvokerRequests.delete(mvc, user.sessionJwt(), key);

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, "access-denied");
		verify(repository, times(1)).deleteWithAccessByKeys(anyString(), anyCollection());
		assertStored(owner, key);
	}

	/** Core reads the stored invoker for the merge after it examined the access with the body read. */
	@ParameterizedTest(name = "the sender is the owner: {0}")
	@ValueSource(booleans = { true, false })
	void patchGivesAccessDeniedAndChangesNothingWhenTheSenderIsLockedBeforeTheWrite(boolean sentByTheOwner)
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser editor = logInANewUser();
		LoggedInUser sender = sentByTheOwner ? owner : editor;
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, editor, "edit");
		InvokerChanges.Read read = InvokerChanges.read(mvc, sender, key);
		Runnable lock = lockOf(sender);
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(invocation -> {
			if (done.compareAndSet(false, true)) {
				lock.run();
			}
			return invocation.callRealMethod();
		}).given(repository).findWithAccessByKey(anyString(), anyString());

		MvcTestResult change = InvokerRequests.patch(mvc, sender.sessionJwt(), key, read.etag(),
				"{\"description\": \"" + NEW_DESCRIPTION + "\"}");

		assertThat(done).as("the lock ran").isTrue();
		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/** Core looks for the invoker with the name of the file directly before it replaces this invoker. */
	@Test
	void uploadWithReplaceGivesAccessDeniedAndChangesNothingWhenTheOwnerIsLockedBeforeTheReplace()
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		Runnable lock = lockOf(owner);
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(invocation -> {
			if (done.compareAndSet(false, true)) {
				lock.run();
			}
			return invocation.callRealMethod();
		}).given(repository).findOfOwnerByNameKey(anyString(), anyString());

		MvcTestResult upload = InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()));

		assertThat(done).as("the lock ran").isTrue();
		LoginRequests.assertProblem(upload, HttpStatus.FORBIDDEN, "access-denied");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/**
	 * The sender has only the entry for each OpenCelium user, and it drops to {@code view} after the examination of the
	 * list: the conditional delete keeps that invoker and deletes the own invoker of the sender.
	 */
	@Test
	void deleteListKeepsTheInvokerWhenAnotherWriteLowersTheEntryForEveryoneToViewBeforeTheWrite() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String ownKey = InvokerChanges.upload(mvc, user, "tracker.xml", InvokerFiles.paginationExample());
		String sharedKey = InvokerChanges.uploadExample(mvc, owner);
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), sharedKey,
				InvokerRequests.shareWithEveryoneBody("delete")))
			.as("the share with everyone at delete")
			.hasStatusOk();
		clearInvocations(repository);
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(invocation -> {
			if (done.compareAndSet(false, true)) {
				storedAcl(sharedKey, new Document("$set",
						new Document("acl", List.of(new Document("kind", "everyone").append("level", "view")))));
			}
			return invocation.callRealMethod();
		}).given(repository).deleteWithAccessByKeys(anyString(), anyCollection());

		MvcTestResult delete = InvokerRequests.deleteList(mvc, user.sessionJwt(), ownKey, sharedKey);

		assertThat(delete).as("the delete of the list").hasStatus(HttpStatus.NO_CONTENT);
		verify(repository, times(1)).deleteWithAccessByKeys(anyString(), anyCollection());
		assertStored(owner, sharedKey);
		assertThat(mongo.getCollection(COLLECTION).countDocuments(new Document("_id", ownKey)))
			.as("the stored documents of the own invoker of the sender").isZero();
	}

	/** The read of the owner succeeds, and the database still holds the invoker. */
	private void assertStored(LoggedInUser owner, String key) {
		assertThat(InvokerRequests.read(mvc, owner.sessionJwt(), key)).as("the read of the owner").hasStatusOk();
		assertThat(mongo.getCollection(COLLECTION).countDocuments(new Document("_id", key)))
			.as("the stored documents of the invoker").isEqualTo(1L);
	}

	/** The default admin locks the user. It runs on another thread, so that the login of the request stays as it is. */
	private Runnable lockOf(LoggedInUser user) {
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		return () -> CompletableFuture
			.runAsync(() -> assertThat(UserRequests.change(mvc, defaultAdmin, user.userId(), "{\"locked\": true}"))
				.as("the lock of the sender").hasStatusOk())
			.join();
	}

	/** Removes the ACL entry of the OpenCelium user with the plain template, as another request would remove it. */
	private void removeEntryOf(String key, LoggedInUser user) {
		storedAcl(key, new Document("$pull", new Document("acl", new Document("userId", user.userId()))));
	}

	/** Sets the ACL entries to 1 entry with the level for the OpenCelium user, as another request of the owner would. */
	private void setEntryOf(String key, LoggedInUser user, String level) {
		storedAcl(key, new Document("$set", new Document("acl",
				List.of(new Document("kind", "user").append("userId", user.userId()).append("level", level)))));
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
