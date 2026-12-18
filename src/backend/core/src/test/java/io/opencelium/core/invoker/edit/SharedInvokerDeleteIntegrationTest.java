package io.opencelium.core.invoker.edit;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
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
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An OpenCelium user with an ACL entry {@code delete} on an invoker of another owner deletes the invoker with
 * {@code DELETE /api/invokers/{key}}, or with the delete of a list {@code POST /api/invokers/delete}, also together with
 * an own invoker. The response has the status code 204, and the invoker is gone for the owner too: the read of the
 * owner gives 404, the list of the owner does not have it, and the database keeps no document of it. The access level
 * {@code admin} contains {@code delete}, and the ACL entry for each OpenCelium user of the tenant gives its access
 * level too.
 * <p>
 * A refused request: an OpenCelium user with {@code view} or {@code edit} gets the status code 403 with
 * {@code access-denied}, and core deletes nothing. A delete of a list examines the access for each invoker key first:
 * a list with 1 or more invoker keys with an access level below {@code delete} gets 403 with the field {@code keys},
 * which names each such key, and core deletes no invoker of the list, also no own invoker. 404 comes before 403: a
 * list with an invoker key without access and an invoker key with {@code view} gets 404 with
 * {@code invoker-not-found}, whose field {@code keys} names only the keys without access, and core deletes nothing. The
 * OpenCelium users of the tests have the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class SharedInvokerDeleteIntegrationTest {

	private static final String COLLECTION = "invokers";

	private static final String VIEW = "view";

	private static final String EDIT = "edit";

	private static final String DELETE = "delete";

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SharedInvokerDeleteIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** Each access level contains the lower ones, so {@code admin} permits a delete too. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "delete", "admin" })
	void deleteGivesNoContentAndTheInvokerIsGoneWhenTheEntryOfTheUserIsDeleteOrAdmin(String level) {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, level);

		MvcTestResult delete = InvokerRequests.delete(mvc, user.sessionJwt(), key);

		assertThat(delete).as("the delete of the user with the entry %s", level).hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
	}

	@Test
	void deleteGivesNoContentAndTheInvokerIsGoneWhenTheUserHasOnlyTheEntryForEveryoneAtDelete() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), key, InvokerRequests.shareWithEveryoneBody(DELETE)))
			.as("the share with everyone at delete").hasStatusOk();

		MvcTestResult delete = InvokerRequests.delete(mvc, user.sessionJwt(), key);

		assertThat(delete).as("the delete of the user with the entry for everyone").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
	}

	@Test
	void deleteListGivesNoContentAndDeletesBothInvokersWhenTheListHasAnOwnInvokerAndAnInvokerWithADeleteEntry() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String ownKey = InvokerChanges.upload(mvc, user, "tracker.xml", InvokerFiles.paginationExample());
		String sharedKey = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, sharedKey, user, DELETE);

		MvcTestResult delete = InvokerRequests.deleteList(mvc, user.sessionJwt(), ownKey, sharedKey);

		assertThat(delete).as("the delete of the list").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, sharedKey);
		assertGone(user, ownKey);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "edit" })
	void deleteGivesAccessDeniedAndDeletesNothingWhenTheEntryOfTheUserIsBelowDelete(String level)
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, level);
		InvokerChanges.Read before = InvokerChanges.read(mvc, owner, key);

		MvcTestResult delete = InvokerRequests.delete(mvc, user.sessionJwt(), key);

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, "access-denied");
		InvokerChanges.assertUnchanged(mvc, owner, key, before);
		assertStored(key);
	}

	/**
	 * The list names an own invoker of the user, an invoker with the entry {@code delete} and the invoker with the entry
	 * of the case. Core examines each key before the delete, so the 2 invokers that the user can delete stay too.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "edit" })
	void deleteListGivesAccessDeniedThatNamesTheKeyAndDeletesNothingWhenOneKeyHasAnEntryBelowDelete(String level) {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String ownKey = InvokerChanges.upload(mvc, user, "tracker.xml", InvokerFiles.paginationExample());
		String deletableKey = InvokerChanges.upload(mvc, owner, "token-desk.xml",
				InvokerFiles.authenticationExample());
		assertShared(owner, deletableKey, user, DELETE);
		String refusedKey = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, refusedKey, user, level);

		MvcTestResult delete = InvokerRequests.deleteList(mvc, user.sessionJwt(), ownKey, deletableKey, refusedKey);

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(delete), "$.keys")).as("the refused keys")
			.containsExactly(refusedKey);
		assertKept(user, ownKey);
		assertKept(owner, deletableKey);
		assertKept(owner, refusedKey);
	}

	@Test
	void deleteListGivesAccessDeniedThatNamesEachRefusedKeyAndDeletesNothingWhenTwoKeysHaveAnEntryBelowDelete() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String viewKey = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, viewKey, user, VIEW);
		String editKey = InvokerChanges.upload(mvc, owner, "tracker.xml", InvokerFiles.paginationExample());
		assertShared(owner, editKey, user, EDIT);

		MvcTestResult delete = InvokerRequests.deleteList(mvc, user.sessionJwt(), viewKey, editKey);

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(delete), "$.keys")).as("the refused keys")
			.containsExactlyInAnyOrder(viewKey, editKey);
		assertKept(owner, viewKey);
		assertKept(owner, editKey);
	}

	/**
	 * The list names an own invoker of the user, an invoker with the entry {@code view}, an invoker of the owner without
	 * an entry for the user, and an invoker key that no invoker has. Core examines the access of each key first, and
	 * 404 comes before 403, so the response does not name the key with {@code view}, and the own invoker stays.
	 */
	@Test
	void deleteListGivesInvokerNotFoundThatNamesOnlyTheKeysWithoutAccessAndDeletesNothingWhenTheListAlsoHasAViewKey() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String ownKey = InvokerChanges.upload(mvc, user, "token-desk.xml", InvokerFiles.authenticationExample());
		String viewKey = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, viewKey, user, VIEW);
		String keyWithoutAccess = InvokerChanges.upload(mvc, owner, "tracker.xml", InvokerFiles.paginationExample());
		String unknownKey = unknownKey();

		MvcTestResult delete = InvokerRequests.deleteList(mvc, user.sessionJwt(), ownKey, viewKey, keyWithoutAccess,
				unknownKey);

		LoginRequests.assertProblem(delete, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(delete), "$.keys")).as("the keys without access")
			.containsExactlyInAnyOrder(keyWithoutAccess, unknownKey);
		assertKept(user, ownKey);
		assertKept(owner, viewKey);
		assertKept(owner, keyWithoutAccess);
	}

	/** A share by the owner with the username of the OpenCelium user, which must succeed. */
	private void assertShared(LoggedInUser owner, String key, LoggedInUser user, String level) {
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareBody(usernameOf(user), level)))
			.as("the share with the level %s", level)
			.hasStatusOk();
	}

	/**
	 * The read of the owner gives 404, the list of the owner does not have the invoker, and the database keeps no
	 * document with the invoker key.
	 */
	private void assertGone(LoggedInUser owner, String key) {
		LoginRequests.assertProblem(InvokerRequests.read(mvc, owner.sessionJwt(), key), HttpStatus.NOT_FOUND,
				"invoker-not-found");
		assertThat(InvokerRequests.listedAccessOf(InvokerRequests.list(mvc, owner.sessionJwt())))
			.as("the list of the owner").doesNotContainKey(key);
		assertThat(mongo.getCollection(COLLECTION).countDocuments(new Document("_id", key)))
			.as("the stored documents of the deleted invoker").isZero();
	}

	/** The read of the owner succeeds, and the database keeps the document with the invoker key. */
	private void assertKept(LoggedInUser owner, String key) {
		assertThat(InvokerRequests.read(mvc, owner.sessionJwt(), key)).as("the read of a kept invoker")
			.hasStatusOk();
		assertStored(key);
	}

	private void assertStored(String key) {
		assertThat(mongo.getCollection(COLLECTION).countDocuments(new Document("_id", key)))
			.as("the stored documents of the kept invoker").isEqualTo(1L);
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

	/** An invoker key of the form of core that no invoker has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
