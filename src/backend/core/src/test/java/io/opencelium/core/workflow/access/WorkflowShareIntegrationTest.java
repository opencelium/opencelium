package io.opencelium.core.workflow.access;

import java.nio.file.Path;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.share.SharedResource;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.StoredGlobalVariables.everyoneEntry;
import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The owner of a workflow, the tenant admin and each OpenCelium user with the access level {@code admin} on it read the
 * owner and the ACL entries with {@code GET /api/workflows/{key}/access}, and set, change or remove 1 ACL entry with
 * {@code PUT /api/workflows/{key}/access}, without the header {@code If-Match}. The 2 responses show the username of
 * the owner and the ACL entries, each with a username or with {@code everyone}. A workflow accepts the 5 access levels
 * {@code view}, {@code execute}, {@code edit}, {@code delete} and {@code admin} for 1 OpenCelium user, and
 * {@code delete} or lower for each OpenCelium user of the tenant. A session JWT is sufficient, also without a role.
 * <ul>
 * <li>With {@code view} or {@code execute}, the read of the workflow gives 200. A change, a delete, the check with the
 * workflow key, a share and a read of the ACL entries give 403 and {@code access-denied}, also with an old revision
 * number. With {@code edit} and {@code delete}, the 2 access endpoints still give 403.</li>
 * <li>Without an access level, also after {@code none}, each request gives 404 and {@code workflow-not-found}, the same
 * response as for a workflow key that no workflow has. Core examines the access before the body of a share.</li>
 * <li>An ACL entry for the owner, for an unknown OpenCelium user and for everyone with {@code admin} gives 400.</li>
 * <li>A share keeps the owner, the revision number and each other field of the workflow. Each share that changes an ACL
 * entry writes 1 log line with usernames only.</li>
 * <li>The write of the ACL entries examines the access level and the stored list again. The 2 tests of the write call
 * it through the contract of the share, because no request reaches the moment between the read and the write.</li>
 * </ul>
 * The other OpenCelium users of the tests have the role {@code MEMBER}, if a test does not say that they are tenant
 * admins.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@Import(StepBeforeTheBody.class)
@ExtendWith(OutputCaptureExtension.class)
class WorkflowShareIntegrationTest {

	private static final String NOT_FOUND = "workflow-not-found";

	private static final String ACCESS_DENIED = "access-denied";

	/** The header {@code ETag} of a new workflow. */
	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	/** A key in the form of a workflow key that no workflow has. */
	private static final String UNKNOWN_KEY = "AAAAAAAAAAAAAAAAAAAAAA";

	/** A raw request with only its necessary fields. */
	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowShareIntegrationTest.class, () -> dataDir);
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
	TokenSignature signature;

	@Autowired
	StepBeforeTheBody body;

	/** The resources with ACL entries of each feature. */
	@Autowired
	List<SharedResource> sharedResources;

	/** Each test starts without a workflow: an ACL entry for everyone shows in the list of each test. */
	@BeforeEach
	void removeEachWorkflow() {
		mongo.getCollection(StoredWorkflows.COLLECTION).deleteMany(new Document());
	}

	@AfterEach
	void removeTheStep() {
		body.clear();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute", "edit", "delete", "admin" })
	void shareGivesTheOwnerAndTheNewEntryWhenTheOwnerSharesWithAUserAtTheLevel(String level) throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = make(owner, "Sync tickets");

		MvcTestResult share = share(owner, key, ben, level);

		assertAccess("the response of the share", share, owner, entry(ben, level));
		assertAccess("the read of the access", readAccess(owner, key), owner, entry(ben, level));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute", "edit", "delete" })
	void shareGivesTheReadToAnotherUserUntilNoneWhenTheOwnerSharesWithEveryoneAtTheLevel(String level)
			throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = make(owner, "Sync tickets");

		MvcTestResult share = shareWithEveryone(owner, key, level);

		assertAccess("the response of the share", share, owner, entryForEveryone(level));
		assertAccess("the read of the access", readAccess(owner, key), owner, entryForEveryone(level));
		MvcTestResult read = WorkflowRequests.read(mvc, ben.sessionJwt(), key);
		assertThat(read).as("the read of another user").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).containsEntry("access", level);
		assertAccess("the removal of the entry", shareWithEveryone(owner, key, "none"), owner);
		LoginRequests.assertProblem(WorkflowRequests.read(mvc, ben.sessionJwt(), key), HttpStatus.NOT_FOUND, NOT_FOUND);
	}

	/**
	 * The change of the owner gives the workflow the revision number 2, so 1 is an old revision number. The delete and the
	 * share do not use {@code If-Match}. The sender also tries to give itself {@code admin}.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute" })
	void readGivesTheLevelAndEachOtherRequestGivesAccessDeniedAndChangesNothingWhenTheEntryOfTheSenderIsBelowEdit(
			String level) {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String key = make(owner, "Sync tickets");
		assertThat(change(owner, key, FIRST_ETAG)).as("the change of the owner").hasStatusOk();
		assertShared(owner, key, ben, level);
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult read = WorkflowRequests.read(mvc, ben.sessionJwt(), key);

		assertThat(read).as("the read of the user with the entry").hasStatusOk();
		assertThat(etagsOf(read)).as("the header ETag").containsExactly(SECOND_ETAG);
		assertThat(WorkflowRequests.fieldsOf(read)).containsEntry("access", level);
		for (String ifMatch : new String[] { SECOND_ETAG, FIRST_ETAG, null }) {
			assertAccessDenied("the change with If-Match " + ifMatch, change(ben, key, ifMatch));
			assertAccessDenied("the patch with If-Match " + ifMatch, patch(ben, key, ifMatch));
		}
		assertAccessDenied("the check with the workflow key", check(ben, key));
		assertAccessDenied("the delete", WorkflowRequests.delete(mvc, ben.sessionJwt(), key));
		assertAccessDenied("the delete with the old revision number", deleteWithIfMatch(ben, key, FIRST_ETAG));
		assertAccessDenied("the share with another user", share(ben, key, carl, "view"));
		assertAccessDenied("the share with the sender", share(ben, key, ben, "admin"));
		assertAccessDenied("the share with the old revision number", shareWithIfMatch(ben, key, FIRST_ETAG, carl));
		assertAccessDenied("the read of the access", readAccess(ben, key));
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the workflow after the refused requests")
			.isEqualTo(before);
	}

	/** With {@code admin}, core accepts the first share, so only the access level refuses it before. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "edit", "delete" })
	void shareAndReadAccessGiveAccessDeniedAndChangeNothingUntilTheEntryOfTheSenderIsAdmin(String level)
			throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String key = make(owner, "Sync tickets");
		assertShared(owner, key, ben, level);
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult share = share(ben, key, carl, "view");
		MvcTestResult shareWithItself = share(ben, key, ben, "admin");
		MvcTestResult read = readAccess(ben, key);

		assertAccessDenied("the share with another user", share);
		assertAccessDenied("the share with the sender", shareWithItself);
		assertAccessDenied("the read of the access", read);
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the workflow after the refused requests")
			.isEqualTo(before);
		assertShared(owner, key, ben, "admin");
		assertAccess("the share with admin", share(ben, key, carl, "view"), owner, entry(ben, "admin"),
				entry(carl, "view"));
	}

	/** The sender is not the owner, and the response names the owner of the workflow. */
	@Test
	void shareRemovesTheEntryAndKeepsTheOtherEntriesWhenAUserWithAnAdminEntrySetsNone() throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String key = make(owner, "Sync tickets");
		assertShared(owner, key, ben, "admin");
		assertShared(owner, key, carl, "edit");
		assertThat(shareWithEveryone(owner, key, "view")).as("the share with everyone").hasStatusOk();

		MvcTestResult removal = share(ben, key, carl, "none");

		assertAccess("the response of the removal", removal, owner, entry(ben, "admin"), entryForEveryone("view"));
		assertAccess("the read of the access by the owner", readAccess(owner, key), owner, entry(ben, "admin"),
				entryForEveryone("view"));
		assertAccess("the read of the access by the user with admin", readAccess(ben, key), owner,
				entry(ben, "admin"), entryForEveryone("view"));
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow")
			.containsEntry("acl", List.of(userEntry(ben, "admin"), everyoneEntry("view")));
	}

	@Test
	void eachRequestGivesNotFoundAndTheListIsEmptyWhenTheOwnerSetsTheEntryOfTheUserToNone() throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = make(owner, "Sync tickets");
		assertShared(owner, key, ben, "admin");
		assertThat(WorkflowRequests.read(mvc, ben.sessionJwt(), key)).as("the read before the removal").hasStatusOk();

		MvcTestResult removal = share(owner, key, ben, "none");

		assertAccess("the response of the removal", removal, owner);
		for (MvcTestResult response : List.of(WorkflowRequests.read(mvc, ben.sessionJwt(), key),
				change(ben, key, FIRST_ETAG), patch(ben, key, FIRST_ETAG), check(ben, key),
				WorkflowRequests.delete(mvc, ben.sessionJwt(), key), share(ben, key, ben, "view"),
				readAccess(ben, key))) {
			LoginRequests.assertProblem(response, HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		assertThat(WorkflowRequests.entriesOf(WorkflowRequests.list(mvc, ben.sessionJwt())))
			.as("the list of the user without the entry")
			.isEmpty();
	}

	/**
	 * The workflow has an ACL entry for another OpenCelium user. The body of the third share is not correct, so core
	 * examines the access before the body. The owner then deletes the workflow, so that the 2 responses for 1 key can be
	 * equal in each byte.
	 */
	@Test
	void readAccessAndShareGiveTheResponseOfAnUnknownKeyAndChangeNothingWhenTheSenderHasNoAccess() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		LoggedInUser other = aMember();
		String key = make(owner, "Sync tickets");
		assertShared(owner, key, ben, "admin");
		Document before = StoredWorkflows.workflow(mongo, key);

		List<MvcTestResult> withoutAccess = accessRequestsOf(other, key);

		assertThat(StoredWorkflows.workflow(mongo, key)).as("the workflow after the refused requests")
			.isEqualTo(before);
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), key)).as("the delete of the owner")
			.hasStatus(HttpStatus.NO_CONTENT);
		List<MvcTestResult> ofAnUnknownKey = accessRequestsOf(other, key);
		for (MvcTestResult response : withoutAccess) {
			LoginRequests.assertProblem(response, HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		assertThat(withoutAccess).extracting(LoginRequests::bodyOf)
			.as("the bodies")
			.isEqualTo(ofAnUnknownKey.stream().map(LoginRequests::bodyOf).toList());
	}

	@Test
	void readAccessAndShareGiveNotFoundToAMemberAndTheTenantAdminWhenNoWorkflowHasTheKey() {
		LoggedInUser ben = aMember();

		for (LoggedInUser sender : List.of(aMember(), anAdmin())) {
			LoginRequests.assertProblem(readAccess(sender, UNKNOWN_KEY), HttpStatus.NOT_FOUND, NOT_FOUND);
			LoginRequests.assertProblem(share(sender, UNKNOWN_KEY, ben, "view"), HttpStatus.NOT_FOUND, NOT_FOUND);
		}
	}

	/** The test moves the workflow to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void readAccessAndShareGiveNotFoundToTheOwnerAndTheTenantAdminWhenTheWorkflowIsInAnotherTenant() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = make(owner, "Sync tickets");
		StoredWorkflows.setField(mongo, key, "tenantId", "another-tenant");
		Document before = StoredWorkflows.workflow(mongo, key);

		for (LoggedInUser sender : List.of(owner, anAdmin())) {
			LoginRequests.assertProblem(readAccess(sender, key), HttpStatus.NOT_FOUND, NOT_FOUND);
			LoginRequests.assertProblem(share(sender, key, ben, "view"), HttpStatus.NOT_FOUND, NOT_FOUND);
		}

		assertThat(StoredWorkflows.workflow(mongo, key)).as("the workflow of the other tenant").isEqualTo(before);
	}

	@Test
	void shareSetsTheEntryAndKeepsTheOwnerWhenTheTenantAdminSharesAWorkflowOfAnotherOwner() throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		String key = make(owner, "Sync tickets");

		MvcTestResult share = share(admin, key, ben, "edit");

		assertAccess("the response of the share", share, owner, entry(ben, "edit"));
		assertAccess("the read of the access by the tenant admin", readAccess(admin, key), owner, entry(ben, "edit"));
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow")
			.containsEntry("owner", owner.userId());
	}

	/** A change needs the revision number that the HTTP client read, so a share must not make it old. */
	@Test
	void shareKeepsTheRevisionNumberAndEachOtherFieldWhenItSetsChangesAndRemovesAnEntry() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = make(owner, "Sync tickets");
		Document before = withoutTheEntries(StoredWorkflows.workflow(mongo, key));

		for (String level : List.of("edit", "view", "none")) {
			assertShared(owner, key, ben, level);

			assertThat(etagsOf(WorkflowRequests.read(mvc, owner.sessionJwt(), key)))
				.as("the header ETag after the share with the level %s", level)
				.containsExactly(FIRST_ETAG);
			assertThat(withoutTheEntries(StoredWorkflows.workflow(mongo, key)))
				.as("the workflow after the share with the level %s", level)
				.isEqualTo(before);
		}
	}

	/** The share runs after core examined the access for the change, and before the write of the change. */
	@Test
	void changeKeepsTheNewEntryWhenTheOwnerSharesTheWorkflowWhileTheBodyOfTheChangeArrives() throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = make(owner, "Sync tickets");
		body.set(() -> assertShared(owner, key, ben, "edit"));

		MvcTestResult change = change(owner, key, FIRST_ETAG);

		assertThat(change).as("the change").hasStatusOk();
		assertThat(body.isWaiting()).as("the share still waits for the body").isFalse();
		assertThat(WorkflowRequests.fieldsOf(WorkflowRequests.read(mvc, ben.sessionJwt(), key)))
			.as("the read of the user with the new entry")
			.containsEntry("name", "Sync orders")
			.containsEntry("access", "edit");
		assertAccess("the read of the access", readAccess(owner, key), owner, entry(ben, "edit"));
	}

	/** {@code OWNER} stands for the username of the owner. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("refusedShares")
	void shareGivesTheErrorCodeAndChangesNothingWhenCoreRefusesTheEntry(String form, String request, String code) {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = make(owner, "Sync tickets");
		assertShared(owner, key, ben, "admin");
		Document before = StoredWorkflows.workflow(mongo, key);
		String json = request.replace("OWNER", usernameOf(owner));

		MvcTestResult byTheOwner = WorkflowRequests.share(mvc, owner.sessionJwt(), key, json);
		MvcTestResult byTheUserWithAdmin = WorkflowRequests.share(mvc, ben.sessionJwt(), key, json);

		LoginRequests.assertProblem(byTheOwner, HttpStatus.BAD_REQUEST, code);
		LoginRequests.assertProblem(byTheUserWithAdmin, HttpStatus.BAD_REQUEST, code);
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the workflow after the refused shares").isEqualTo(before);
	}

	static Stream<Arguments> refusedShares() {
		return Stream.of(
				arguments("a lower level for the owner", "{\"user\": \"OWNER\", \"level\": \"edit\"}",
						"owner-access-entry"),
				arguments("none for the owner", "{\"user\": \"OWNER\", \"level\": \"none\"}", "owner-access-entry"),
				arguments("an unknown user", "{\"user\": \"nobody@example.com\", \"level\": \"view\"}",
						"unknown-user"),
				arguments("admin for everyone", "{\"everyone\": true, \"level\": \"admin\"}",
						"invalid-access-request"),
				arguments("an unknown level", "{\"everyone\": true, \"level\": \"read\"}", "invalid-access-request"),
				arguments("a body without a level", "{\"everyone\": true}", "invalid-access-request"));
	}

	/** The owner had the role {@code MEMBER} at the make, and its later session JWT has no role. */
	@Test
	void readAccessAndShareNeedASessionJwtAndNoRoleWhenTheOwnerShares() throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = make(owner, "Sync tickets");
		LoggedInUser withoutARole = new LoggedInUser(owner.userId(),
				SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, owner.userId(), Set.of()));

		MvcTestResult withoutASession = mvc.put()
			.uri(WorkflowRequests.PATH + "/{key}/access", key)
			.contentType(MediaType.APPLICATION_JSON)
			.content(InvokerRequests.shareBody(usernameOf(ben), "view"))
			.exchange();

		assertThat(withoutASession).as("the share without a session JWT").hasStatus(HttpStatus.UNAUTHORIZED);
		assertAccess("the read of the access without a role", readAccess(withoutARole, key), owner);
		assertAccess("the share without a role", share(withoutARole, key, ben, "view"), owner, entry(ben, "view"));
	}

	/** The first share names the OpenCelium user by its email. The last one asks for the state that core has already. */
	@Test
	void shareWritesOneInfoLineWithTheKeyTheLevelAndTheUsernamesOnlyWhenItChangesAnEntry(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String email = "mail" + randomHex() + "@example.com";
		UserDocument ben = UserFixture.aUserWithoutPassword("user" + randomHex())
			.withEmail(email)
			.storeIn(tenantRunner, documents);
		String key = make(owner, "Sync tickets");
		Map<String, String> bodies = new LinkedHashMap<>();
		bodies.put("edit", InvokerRequests.shareBody(email, "edit"));
		bodies.put("view", InvokerRequests.shareWithEveryoneBody("view"));
		bodies.put("none", InvokerRequests.shareBody(ben.username(), "none"));

		Map<String, List<String>> lines = new LinkedHashMap<>();
		bodies.forEach((level, request) -> lines.put(level, linesOfTheShare(output, owner, key, request)));
		List<String> ofTheRepeat = linesOfTheShare(output, owner, key, bodies.get("none"));

		assertThat(lines).allSatisfy((level, ofTheShare) -> assertThat(ofTheShare)
			.as("the log lines of the share with the level %s", level)
			.singleElement()
			.satisfies(line -> assertThat(line)
				.contains(" INFO ", usernameOf(owner), "view".equals(level) ? "everyone" : ben.username())
				.containsPattern("\\bworkflow\\b")
				.containsPattern("\\b" + level + "\\b")
				.doesNotContain(owner.userId(), ben.id(), email, "Sync tickets")));
		assertThat(ofTheRepeat).as("the log lines of the share that changes nothing").isEmpty();
	}

	@Test
	void shareGivesNotFoundAndKeepsNothingWhenTheOwnerRemovesTheEntryOfTheSenderWhileTheBodyArrives() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String key = make(owner, "Sync tickets");
		assertShared(owner, key, ben, "admin");
		body.set(() -> assertShared(owner, key, ben, "none"));

		MvcTestResult share = share(ben, key, carl, "admin");

		LoginRequests.assertProblem(share, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(body.isWaiting()).as("the removal still waits for the body").isFalse();
		assertThat(entriesOf(key)).as("the stored ACL entries").isEmpty();
	}

	@Test
	void shareGivesAccessDeniedAndKeepsNothingWhenTheOwnerLowersTheEntryOfTheSenderWhileTheBodyArrives() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String key = make(owner, "Sync tickets");
		assertShared(owner, key, ben, "admin");
		body.set(() -> assertShared(owner, key, ben, "delete"));

		MvcTestResult share = share(ben, key, carl, "admin");

		assertAccessDenied("the share", share);
		assertThat(body.isWaiting()).as("the lower entry still waits for the body").isFalse();
		assertThat(entriesOf(key)).as("the stored ACL entries").containsExactly(userEntry(ben, "delete"));
	}

	/** The list is the stored one, so only the access level of the sender refuses the write. */
	@Test
	void replaceAclChangesNothingWhenTheSenderHasNoAdminEntryAtTheWrite() {
		LoggedInUser ben = aMember();
		String key = make(aMember(), "Sync tickets");
		StoredWorkflows.setField(mongo, key, "acl", List.of(userEntry(ben, "delete")));
		Document before = StoredWorkflows.workflow(mongo, key);

		boolean replaced = replaceAcl(ben, key, entriesOf(key), userEntry(ben, "admin"));

		assertThat(replaced).as("the write replaced the ACL entries").isFalse();
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(before);
	}

	/** The sender has {@code admin}, so only the ACL entry that another write added refuses the write. */
	@Test
	void replaceAclChangesNothingWhenAnotherWriteChangedTheEntriesAfterTheRead() {
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String key = make(aMember(), "Sync tickets");
		Document ofBen = userEntry(ben, "admin");
		StoredWorkflows.setField(mongo, key, "acl", List.of(ofBen, userEntry(carl, "view")));
		Document before = StoredWorkflows.workflow(mongo, key);

		boolean replaced = replaceAcl(ben, key, List.of(ofBen), ofBen, everyoneEntry("view"));

		assertThat(replaced).as("the write replaced the ACL entries").isFalse();
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(before);
	}

	/** The write of the ACL entries of a workflow by the sender, in the self-host tenant. */
	private boolean replaceAcl(LoggedInUser sender, String key, List<Document> expected, Document... entries) {
		List<SharedResource> workflows = sharedResources.stream()
			.filter(resource -> "workflow".equals(resource.noun()))
			.toList();
		assertThat(workflows).as("the implementation of the contract of the share for the workflows").hasSize(1);
		var principal = new UserPrincipal(sender.userId(), TenantId.SELF_HOST, "session-1", Set.of());
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> workflows.getFirst().replaceAcl(principal, key, expected, List.of(entries)));
	}

	/** The read of the access, a share, and 2 shares that core refuses with 400 when the sender has access. */
	private List<MvcTestResult> accessRequestsOf(LoggedInUser sender, String key) {
		return List.of(readAccess(sender, key), share(sender, key, sender, "admin"),
				WorkflowRequests.share(mvc, sender.sessionJwt(), key, "{\"level\": \"view\"}"),
				WorkflowRequests.share(mvc, sender.sessionJwt(), key, "no JSON"));
	}

	private MvcTestResult share(LoggedInUser sender, String key, LoggedInUser user, String level) {
		return WorkflowRequests.share(mvc, sender.sessionJwt(), key,
				InvokerRequests.shareBody(usernameOf(user), level));
	}

	private MvcTestResult shareWithEveryone(LoggedInUser sender, String key, String level) {
		return WorkflowRequests.share(mvc, sender.sessionJwt(), key, InvokerRequests.shareWithEveryoneBody(level));
	}

	/** A share with the access level {@code view} and the header {@code If-Match}, which a share does not need. */
	private MvcTestResult shareWithIfMatch(LoggedInUser sender, String key, String ifMatch, LoggedInUser user) {
		return mvc.put()
			.uri(WorkflowRequests.PATH + "/{key}/access", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sender.sessionJwt())
			.header(HttpHeaders.IF_MATCH, ifMatch)
			.contentType(MediaType.APPLICATION_JSON)
			.content(InvokerRequests.shareBody(usernameOf(user), "view"))
			.exchange();
	}

	/** A delete with the header {@code If-Match}, which a delete does not need. */
	private MvcTestResult deleteWithIfMatch(LoggedInUser sender, String key, String ifMatch) {
		return mvc.delete()
			.uri(WorkflowRequests.PATH + "/{key}", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sender.sessionJwt())
			.header(HttpHeaders.IF_MATCH, ifMatch)
			.exchange();
	}

	private MvcTestResult readAccess(LoggedInUser reader, String key) {
		return WorkflowRequests.readAccess(mvc, reader.sessionJwt(), key);
	}

	/** A change of the full workflow, with the new workflow name {@code Sync orders}. */
	private MvcTestResult change(LoggedInUser sender, String key, String ifMatch) {
		return WorkflowRequests.change(mvc, sender.sessionJwt(), key, ifMatch, named("Sync orders").toString());
	}

	/** A change of only the workflow name. */
	private MvcTestResult patch(LoggedInUser sender, String key, String ifMatch) {
		return WorkflowRequests.patch(mvc, sender.sessionJwt(), key, ifMatch,
				"[ { \"op\": \"replace\", \"path\": \"/name\", \"value\": \"Sync invoices\" } ]");
	}

	private MvcTestResult check(LoggedInUser sender, String key) {
		return WorkflowRequests.check(mvc, sender.sessionJwt(), named("Sync invoices").put("key", key).toString());
	}

	/** A share with 1 OpenCelium user that must succeed. */
	private void assertShared(LoggedInUser sender, String key, LoggedInUser user, String level) {
		assertThat(share(sender, key, user, level)).as("the share with the level %s", level).hasStatusOk();
	}

	/** Sends a share that must succeed, and gives the new lines of the log that hold the workflow key. */
	private List<String> linesOfTheShare(CapturedOutput output, LoggedInUser sender, String key, String request) {
		int mark = output.getAll().length();
		assertThat(WorkflowRequests.share(mvc, sender.sessionJwt(), key, request)).as("the share %s", request)
			.hasStatusOk();
		return output.getAll().substring(mark).lines().filter(line -> line.contains(key)).toList();
	}

	private static void assertAccessDenied(String description, MvcTestResult response) {
		assertThat(response).as(description).hasStatus(HttpStatus.FORBIDDEN);
		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
	}

	/** The response has the status code 200 and exactly the username of the owner and the ACL entries, in any order. */
	private void assertAccess(String description, MvcTestResult response, LoggedInUser owner, String... entries)
			throws JSONException {
		assertThat(response).as(description).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		String expected = "{\"owner\": \"" + usernameOf(owner) + "\", \"entries\": [" + String.join(", ", entries)
				+ "]}";
		JSONAssert.assertEquals(description, expected, LoginRequests.bodyOf(response), JSONCompareMode.NON_EXTENSIBLE);
	}

	/** The JSON form of the ACL entry of 1 OpenCelium user; the values must need no JSON escape. */
	private String entry(LoggedInUser user, String level) {
		return "{\"user\": \"" + usernameOf(user) + "\", \"level\": \"" + level + "\"}";
	}

	/** The JSON form of the ACL entry for each OpenCelium user of the tenant. */
	private static String entryForEveryone(String level) {
		return "{\"everyone\": true, \"level\": \"" + level + "\"}";
	}

	/** The stored ACL entries of the workflow, in their stored order. */
	private List<Document> entriesOf(String key) {
		return StoredWorkflows.workflow(mongo, key).getList("acl", Document.class);
	}

	private static Document withoutTheEntries(Document stored) {
		Document others = new Document(stored);
		others.remove("acl");
		return others;
	}

	private static List<String> etagsOf(MvcTestResult response) {
		return response.getResponse().getHeaders(HttpHeaders.ETAG);
	}

	/** Makes a workflow without an ACL entry, which core must keep, and gives its key. */
	private String make(LoggedInUser owner, String name) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), named(name).toString()));
	}

	/** A correct workflow with the name and 1 raw request. */
	private static ObjectNode named(String name) {
		return WorkflowFixture.withNode("request_1", REQUEST).put("name", name);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** A new OpenCelium user with the role {@code ADMIN}, a tenant admin, logged in. */
	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	private String usernameOf(LoggedInUser user) {
		return LoginRequests.usernameOf(mongo, user);
	}

	private static String randomHex() {
		return HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

}
