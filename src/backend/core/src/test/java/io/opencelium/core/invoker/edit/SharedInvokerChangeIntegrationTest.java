package io.opencelium.core.invoker.edit;

import java.nio.file.Path;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.InvokerRequests.ListedAccess;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An OpenCelium user with an ACL entry {@code edit} on an invoker of another owner changes the invoker with each of the
 * 3 change endpoints: {@code PUT /api/invokers/{key}}, {@code PUT /api/invokers/{key}/operations/{id}} and
 * {@code PATCH /api/invokers/{key}}. The change has the rules of a change by the owner: the header {@code If-Match}
 * with the revision number of the read, the status code 200 and the next revision number in the header {@code ETag},
 * 412 with {@code revision-mismatch} for an old revision number, and 428 with {@code revision-required} without the
 * header. The access levels {@code delete} and {@code admin} contain {@code edit}, and the ACL entry for each
 * OpenCelium user of the tenant gives its access level too. A change keeps the owner and the ACL entries, so the
 * invoker names of the owner stay unique: the name of another invoker of the owner gets 409 with
 * {@code invoker-name-in-use}, and the name of an own invoker of the OpenCelium user who changes is permitted.
 * <p>
 * A refused request: core examines the access before the header {@code If-Match}. An OpenCelium user with
 * {@code view} gets the status code 403 with {@code access-denied} at each change endpoint, also with an old revision
 * number and without the header, and core changes nothing. An OpenCelium user without an access level gets the
 * response of an invoker key that no invoker has, also without the header, while another OpenCelium user has an ACL
 * entry. The OpenCelium users of the tests have the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class SharedInvokerChangeIntegrationTest {

	private static final String COLLECTION = "invokers";

	/** The description that each change of {@link Change} gives. */
	private static final String NEW_DESCRIPTION = "The tickets of the help desk.";

	/** The ID of the second operation of {@link InvokerFiles#example()}. */
	private static final String OPERATION_ID = "createTicket";

	/** The invoker name of {@link InvokerFiles#authenticationExample()}. */
	private static final String TOKEN_DESK = "Example Token Desk";

	private static final String VIEW = "view";

	private static final String EDIT = "edit";

	private static final String OWNER_ACCESS = "admin";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SharedInvokerChangeIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@ParameterizedTest(name = "{0}")
	@EnumSource(Change.class)
	void changeGivesTheChangeAndTheNextEtagWhenTheUserHasAnEditEntry(Change change) {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, EDIT);
		InvokerChanges.Read read = InvokerChanges.read(mvc, user, key);
		assertThat(read.etag()).as("the header ETag of the read of the user").isEqualTo("\"1\"");

		MvcTestResult result = change.send(mvc, user, key, read.etag(), read.body());

		assertThat(result).as("the change of the user with the entry edit").hasStatusOk();
		assertThat(result.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly("\"2\"");
		InvokerChanges.Read readOfTheOwner = InvokerChanges.read(mvc, owner, key);
		assertThat(readOfTheOwner.etag()).as("the header ETag of the next read of the owner").isEqualTo("\"2\"");
		assertThat(change.changedValueOf(readOfTheOwner.body())).as("the changed description in the read of the owner")
			.isEqualTo(NEW_DESCRIPTION);
	}

	/** Each access level contains the lower ones, so {@code delete} and {@code admin} permit a change. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "delete", "admin" })
	void patchGivesTheChangeWhenTheEntryOfTheUserIsAboveEdit(String level) {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, level);
		InvokerChanges.Read read = InvokerChanges.read(mvc, user, key);

		MvcTestResult result = Change.PARTS.send(mvc, user, key, read.etag(), read.body());

		assertThat(result).as("the change of the user with the entry %s", level).hasStatusOk();
		assertThat(Change.PARTS.changedValueOf(InvokerChanges.read(mvc, owner, key).body()))
			.as("the changed description in the read of the owner").isEqualTo(NEW_DESCRIPTION);
	}

	@Test
	void patchGivesTheChangeWhenTheUserHasOnlyTheEntryForEveryoneAtEdit() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), key, InvokerRequests.shareWithEveryoneBody(EDIT)))
			.as("the share with everyone at edit").hasStatusOk();
		InvokerChanges.Read read = InvokerChanges.read(mvc, user, key);

		MvcTestResult result = Change.PARTS.send(mvc, user, key, read.etag(), read.body());

		assertThat(result).as("the change of the user with the entry for everyone").hasStatusOk();
		assertThat(Change.PARTS.changedValueOf(InvokerChanges.read(mvc, owner, key).body()))
			.as("the changed description in the read of the owner").isEqualTo(NEW_DESCRIPTION);
	}

	/**
	 * The invoker has an ACL entry of each kind before the change: the entry {@code edit} of the user who changes, the
	 * entry {@code view} of another OpenCelium user, and the entry for each OpenCelium user.
	 */
	@Test
	void changeKeepsTheOwnerAndTheAclEntriesWhenAUserWithAnEditEntryChangesTheInvoker() throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		LoggedInUser viewer = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, EDIT);
		assertShared(owner, key, viewer, VIEW);
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), key, InvokerRequests.shareWithEveryoneBody(VIEW)))
			.as("the share with everyone at view").hasStatusOk();
		String accessBefore = accessOf(owner, key);
		InvokerChanges.Read read = InvokerChanges.read(mvc, user, key);

		MvcTestResult result = Change.FULL.send(mvc, user, key, read.etag(), read.body());

		assertThat(result).as("the change of the user with the entry edit").hasStatusOk();
		JSONAssert.assertEquals("the owner and the ACL entries after the change", accessBefore, accessOf(owner, key),
				JSONCompareMode.STRICT);
		assertThat(storedOwnerOf(key)).as("the stored owner").isEqualTo(owner.userId());
		assertThat(InvokerRequests.listedAccessOf(InvokerRequests.list(mvc, owner.sessionJwt())))
			.as("the item of the invoker in the list of the owner")
			.containsEntry(key, new ListedAccess(usernameOf(owner), OWNER_ACCESS));
		assertThat(InvokerRequests.listedAccessOf(InvokerRequests.list(mvc, user.sessionJwt())))
			.as("the item of the invoker in the list of the user")
			.containsEntry(key, new ListedAccess(usernameOf(owner), EDIT));
	}

	/** The invoker keeps its owner, so the new name must be free among the invoker names of the owner. */
	@Test
	void patchGivesInvokerNameInUseAndKeepsNothingWhenAUserWithAnEditEntryGivesTheNameOfAnotherInvokerOfTheOwner()
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.upload(mvc, owner, "tracker.xml", InvokerFiles.paginationExample());
		assertShared(owner, key, user, EDIT);
		InvokerChanges.Read read = InvokerChanges.read(mvc, user, key);

		MvcTestResult result = InvokerRequests.patch(mvc, user.sessionJwt(), key, read.etag(),
				nameBody("EXAMPLE ISSUE TRACKER"));

		LoginRequests.assertProblem(result, HttpStatus.CONFLICT, "invoker-name-in-use");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/** The invoker keeps its owner, so an invoker name of the user who changes it is free for it. */
	@Test
	void patchGivesTheChangedNameWhenAUserWithAnEditEntryGivesTheNameOfAnOwnInvoker() throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		String ownKey = InvokerChanges.upload(mvc, user, "token-desk.xml", InvokerFiles.authenticationExample());
		assertShared(owner, key, user, EDIT);
		InvokerChanges.Read read = InvokerChanges.read(mvc, user, key);
		InvokerChanges.Read ownRead = InvokerChanges.read(mvc, user, ownKey);

		MvcTestResult result = InvokerRequests.patch(mvc, user.sessionJwt(), key, read.etag(), nameBody(TOKEN_DESK));

		assertThat(result).as("the change of the name").hasStatusOk();
		assertThat(JsonPath.<String>read(InvokerChanges.read(mvc, owner, key).body(), "$.name"))
			.as("the name in the next read of the owner").isEqualTo(TOKEN_DESK);
		InvokerChanges.assertUnchanged(mvc, user, ownKey, ownRead);
	}

	/** Core examines the revision number after the access, so an old revision number of a user with edit gets 412. */
	@ParameterizedTest(name = "{0}")
	@EnumSource(Change.class)
	void changeGivesRevisionMismatchAndKeepsTheChangeOfTheOwnerWhenAUserWithAnEditEntrySendsAnOldRevision(
			Change change) throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, EDIT);
		InvokerChanges.Read readOfTheUser = InvokerChanges.read(mvc, user, key);
		InvokerChanges.Read afterTheOwner = changeByTheOwner(owner, key);

		MvcTestResult result = change.send(mvc, user, key, readOfTheUser.etag(), readOfTheUser.body());

		LoginRequests.assertProblem(result, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		InvokerChanges.assertUnchanged(mvc, owner, key, afterTheOwner);
	}

	/** Core examines the header {@code If-Match} after the access, so a user with edit without it gets 428. */
	@ParameterizedTest(name = "{0}")
	@EnumSource(Change.class)
	void changeGivesRevisionRequiredAndChangesNothingWhenAUserWithAnEditEntrySendsNoIfMatch(Change change)
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, EDIT);
		InvokerChanges.Read read = InvokerChanges.read(mvc, user, key);

		MvcTestResult result = change.send(mvc, user, key, null, read.body());

		LoginRequests.assertProblem(result, HttpStatus.PRECONDITION_REQUIRED, "revision-required");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(Change.class)
	void changeGivesAccessDeniedAndChangesNothingWhenTheUserHasAViewEntry(Change change) throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser viewer = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, viewer, VIEW);
		InvokerChanges.Read read = InvokerChanges.read(mvc, viewer, key);

		MvcTestResult result = change.send(mvc, viewer, key, read.etag(), read.body());

		LoginRequests.assertProblem(result, HttpStatus.FORBIDDEN, "access-denied");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/** Core examines the access before the revision number, so the old revision number gives 403 and not 412. */
	@ParameterizedTest(name = "{0}")
	@EnumSource(Change.class)
	void changeGivesAccessDeniedAndChangesNothingWhenTheUserHasAViewEntryAndSendsAnOldRevision(Change change)
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser viewer = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, viewer, VIEW);
		InvokerChanges.Read readOfTheViewer = InvokerChanges.read(mvc, viewer, key);
		InvokerChanges.Read afterTheOwner = changeByTheOwner(owner, key);

		MvcTestResult result = change.send(mvc, viewer, key, readOfTheViewer.etag(), readOfTheViewer.body());

		LoginRequests.assertProblem(result, HttpStatus.FORBIDDEN, "access-denied");
		InvokerChanges.assertUnchanged(mvc, owner, key, afterTheOwner);
	}

	/** Core examines the access before the header {@code If-Match}, so the change gives 403 and not 428. */
	@ParameterizedTest(name = "{0}")
	@EnumSource(Change.class)
	void changeGivesAccessDeniedAndChangesNothingWhenTheUserHasAViewEntryAndSendsNoIfMatch(Change change)
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser viewer = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, viewer, VIEW);
		InvokerChanges.Read read = InvokerChanges.read(mvc, viewer, key);

		MvcTestResult result = change.send(mvc, viewer, key, null, read.body());

		LoginRequests.assertProblem(result, HttpStatus.FORBIDDEN, "access-denied");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/**
	 * Another OpenCelium user has an ACL entry {@code edit}, so the invoker is shared. The test compares the change
	 * without access with the same change after the invoker is gone, so that the 2 responses can be equal in each byte.
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(Change.class)
	void changeGivesTheResponseOfAnUnknownKeyAndChangesNothingWhenTheUserHasNoAccessAndSendsNoIfMatch(Change change)
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		LoggedInUser userWithAnEntry = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, userWithAnEntry, EDIT);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult withoutAccess = change.send(mvc, user, key, null, read.body());

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, "invoker-not-found");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
		removeDirectly(key);
		MvcTestResult ofAnUnknownKey = change.send(mvc, user, key, null, read.body());
		assertThat(withoutAccess.getResponse().getStatus()).as("the status code")
			.isEqualTo(ofAnUnknownKey.getResponse().getStatus());
		assertThat(withoutAccess.getResponse().getContentType()).as("the media type")
			.isEqualTo(ofAnUnknownKey.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	/**
	 * The owner changes the description with its own read, which must succeed, so that the revision number of an
	 * earlier read is old.
	 *
	 * @return the read of the owner after its change
	 */
	private InvokerChanges.Read changeByTheOwner(LoggedInUser owner, String key) {
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		assertThat(InvokerRequests.patch(mvc, owner.sessionJwt(), key, read.etag(),
				"{\"description\": \"The change of the owner.\"}"))
			.as("the change of the owner").hasStatusOk();
		return InvokerChanges.read(mvc, owner, key);
	}

	/** A share by the owner with the username of the OpenCelium user, which must succeed. */
	private void assertShared(LoggedInUser owner, String key, LoggedInUser user, String level) {
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareBody(usernameOf(user), level)))
			.as("the share with the level %s", level)
			.hasStatusOk();
	}

	/** The body of the read of the access by the OpenCelium user, which must succeed. */
	private String accessOf(LoggedInUser user, String key) {
		MvcTestResult access = InvokerRequests.readAccess(mvc, user.sessionJwt(), key);
		assertThat(access).as("the read of the access").hasStatusOk();
		return LoginRequests.bodyOf(access);
	}

	private String storedOwnerOf(String key) {
		Document stored = mongo.getCollection(COLLECTION).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored invoker").isNotNull();
		return stored.getString("owner");
	}

	/** Removes the invoker in the database, without the endpoints, so that its key becomes an unknown key. */
	private void removeDirectly(String key) {
		long removed = mongo.getCollection(COLLECTION).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed invoker").isEqualTo(1L);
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

	/** The body of a {@code PATCH} request with only the invoker name; the name must need no JSON escape. */
	private static String nameBody(String name) {
		return "{\"name\": \"" + name + "\"}";
	}

	/**
	 * The 3 change endpoints. Each request changes 1 description of the example invoker to
	 * {@link SharedInvokerChangeIntegrationTest#NEW_DESCRIPTION}.
	 */
	enum Change {

		/** {@code PUT /api/invokers/{key}}: the JSON form of the read with the new description of the invoker. */
		FULL("$.description") {

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String read) {
				return InvokerRequests.change(mvc, sender.sessionJwt(), key, ifMatch,
						InvokerChanges.withDescription(read, NEW_DESCRIPTION));
			}

		},

		/**
		 * {@code PUT /api/invokers/{key}/operations/{id}}: the second operation of the read, with the operation ID
		 * {@value SharedInvokerChangeIntegrationTest#OPERATION_ID}, and the new description of the operation.
		 */
		OPERATION("$.operations[1].description") {

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String read) {
				ObjectNode operation = (ObjectNode) InvokerChanges.jsonOf(read).get("operations").get(1).deepCopy();
				operation.put("description", NEW_DESCRIPTION);
				return InvokerRequests.changeOperation(mvc, sender.sessionJwt(), key, OPERATION_ID, ifMatch,
						operation.toString());
			}

		},

		/** {@code PATCH /api/invokers/{key}}: only the new description of the invoker. */
		PARTS("$.description") {

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String read) {
				return InvokerRequests.patch(mvc, sender.sessionJwt(), key, ifMatch,
						"{\"description\": \"" + NEW_DESCRIPTION + "\"}");
			}

		};

		/** The JSONPath of the description that the change sets, in the JSON form of the full invoker. */
		private final String changedPath;

		Change(String changedPath) {
			this.changedPath = changedPath;
		}

		/**
		 * @param sender  the OpenCelium user who changes the invoker
		 * @param ifMatch the value of the header {@code If-Match}; {@code null} for a request without the header
		 * @param read    the JSON form of a read of the invoker, the base of the body
		 */
		abstract MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String read);

		/** @return the description that the change sets, in the JSON form of a read of the full invoker */
		String changedValueOf(String jsonForm) {
			return JsonPath.read(jsonForm, changedPath);
		}

	}

}
