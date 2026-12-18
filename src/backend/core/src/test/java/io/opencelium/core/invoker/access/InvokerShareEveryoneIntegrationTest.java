package io.opencelium.core.invoker.access;

import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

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
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An OpenCelium user with the access level {@code admin} sets, changes and removes the ACL entry for each OpenCelium
 * user of the tenant with {@code PUT /api/invokers/{key}/access} and the body {@code {"everyone": true, "level": ...}},
 * without the header {@code If-Match}. The response has the status code 200 and the form of the read of the access: the
 * username of the owner and the ACL entries, where the entry for each OpenCelium user is
 * {@code {"everyone": true, "level": ...}}. An invoker has 1 such entry or less: a second share changes its access
 * level. The level {@code none} removes it and keeps the entries of single OpenCelium users, and the removal of an
 * entry that does not exist changes nothing. The access level for each OpenCelium user is {@code delete} or lower, so
 * that {@code admin} stays with named OpenCelium users: {@code admin} gets the status code 400 with
 * {@code invalid-access-request}, and an OpenCelium user with only the entry for each OpenCelium user at {@code delete}
 * gets the status code 403 with {@code access-denied} at the share.
 * <p>
 * The entry gives its access level to each OpenCelium user of the tenant, also to an OpenCelium user that core adds
 * after the share: the read {@code GET /api/invokers/{key}} gives the invoker, and the list {@code GET /api/invokers}
 * has its item with the username of the owner in {@code owner} and the access level in {@code access}. With an entry
 * for 1 OpenCelium user next to it, the higher access level applies, in each direction, and the owner keeps
 * {@code admin}.
 * After the removal, an OpenCelium user without another entry gets the status code 404 with {@code invoker-not-found}
 * and no item in the list.
 * <p>
 * A share does not change the revision number. Each share that changes the entry writes 1 log line at the log level
 * INFO with the invoker key, the new access level, the username of the sender and {@code everyone}, and with no user
 * ID. A share that changes nothing writes no line. The invoker keys are random, so a line with the invoker key of a
 * case belongs to that case.
 * <p>
 * The entries are set through the endpoint, never written straight into the stored invoker, so that each case runs the
 * share of the entry. The cases share 1 database, and an invoker of an earlier case with an entry for each OpenCelium
 * user is in each later list, so a case examines only the item of its own invoker. No OpenCelium user of the tests has
 * the role {@code ADMIN}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class InvokerShareEveryoneIntegrationTest {

	private static final String OWNER_ACCESS = "admin";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerShareEveryoneIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void shareGivesTheOwnerAndTheEntryForEveryoneWhenTheOwnerSharesWithEveryoneAtView() throws Exception {
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);

		MvcTestResult share = shareWithEveryone(owner, key, "view");

		assertThat(share).as("the share with everyone").hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		String expected = accessJson(usernameOf(owner), everyoneEntry("view"));
		JSONAssert.assertEquals("the response of the share", expected, LoginRequests.bodyOf(share),
				JSONCompareMode.STRICT);
		JSONAssert.assertEquals("the read of the access", expected, accessOf(owner, key), JSONCompareMode.STRICT);
	}

	@Test
	void readGivesTheInvokerWhenAnotherUserReadsAnInvokerSharedWithEveryoneAtView() throws Exception {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertSharedWithEveryone(owner, key, "view");

		MvcTestResult read = InvokerRequests.read(mvc, user.sessionJwt(), key);

		assertThat(read).as("the read by another user of the tenant").hasStatusOk();
		JSONAssert.assertEquals("the JSON form of the read",
				InvokerChanges.withIcon(InvokerFiles.exampleJsonForm(), null), LoginRequests.bodyOf(read),
				JSONCompareMode.STRICT);
	}

	@Test
	void listGivesTheItemWithTheOwnerAndViewWhenTheInvokerIsSharedWithEveryoneAtView() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertSharedWithEveryone(owner, key, "view");

		Map<String, ListedAccess> listed = listedAccessOf(user);

		assertThat(listed).as("the owner and the access level of each item of the list")
			.containsEntry(key, new ListedAccess(usernameOf(owner), "view"));
	}

	@Test
	void readAndListGiveTheInvokerWhenCoreAddsTheUserAfterTheShareWithEveryone() {
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertSharedWithEveryone(owner, key, "view");
		LoggedInUser later = logInANewUser();

		MvcTestResult read = InvokerRequests.read(mvc, later.sessionJwt(), key);
		Map<String, ListedAccess> listed = listedAccessOf(later);

		assertThat(read).as("the read by the user that core added after the share").hasStatusOk();
		assertThat(listed).as("the owner and the access level of each item of the list of the new user")
			.containsEntry(key, new ListedAccess(usernameOf(owner), "view"));
	}

	@Test
	void shareGivesInvalidAccessRequestAndChangesNothingWhenTheLevelForEveryoneIsAdmin() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertSharedWithEveryone(owner, key, "view");
		String before = accessOf(owner, key);

		MvcTestResult share = shareWithEveryone(owner, key, "admin");

		LoginRequests.assertProblem(share, HttpStatus.BAD_REQUEST, "invalid-access-request");
		assertThat(accessOf(owner, key)).as("the read of the access").isEqualTo(before);
		assertThat(listedAccessOf(user)).as("the owner and the access level of each item of the list")
			.containsEntry(key, new ListedAccess(usernameOf(owner), "view"));
	}

	/** The entry for each OpenCelium user gives {@code delete} at most, so it never gives the access endpoints. */
	@Test
	void shareGivesAccessDeniedAndChangesNothingWhenTheSenderHasOnlyTheEntryForEveryoneAtDelete() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		UserDocument carl = storeUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertSharedWithEveryone(owner, key, "delete");
		String before = accessOf(owner, key);

		MvcTestResult shareWithAUser = share(user, key, carl.username(), "view");
		MvcTestResult shareWithEveryone = shareWithEveryone(user, key, "view");

		LoginRequests.assertProblem(shareWithAUser, HttpStatus.FORBIDDEN, "access-denied");
		LoginRequests.assertProblem(shareWithEveryone, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(accessOf(owner, key)).as("the read of the access").isEqualTo(before);
	}

	@Test
	void listGivesTheLevelOfTheUserEntryWhenItIsHigherThanTheEntryForEveryone() throws Exception {
		LoggedInUser owner = logInANewUser();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertSharedWithEveryone(owner, key, "view");
		assertShared(owner, key, usernameOf(ben), "edit");

		Map<String, ListedAccess> listedForBen = listedAccessOf(ben);
		Map<String, ListedAccess> listedForCarl = listedAccessOf(carl);

		assertThat(listedForBen).as("the item of the user with the higher user entry")
			.containsEntry(key, new ListedAccess(usernameOf(owner), "edit"));
		assertThat(listedForCarl).as("the item of a user with only the entry for everyone")
			.containsEntry(key, new ListedAccess(usernameOf(owner), "view"));
		JSONAssert.assertEquals("the read of the access",
				accessJson(usernameOf(owner), everyoneEntry("view"), entry(usernameOf(ben), "edit")),
				accessOf(owner, key), JSONCompareMode.NON_EXTENSIBLE);
	}

	@Test
	void listGivesTheLevelOfTheEntryForEveryoneWhenItIsHigherThanTheUserEntry() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser ben = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, usernameOf(ben), "view");
		assertSharedWithEveryone(owner, key, "edit");

		Map<String, ListedAccess> listed = listedAccessOf(ben);

		assertThat(listed).as("the item of the user with the lower user entry")
			.containsEntry(key, new ListedAccess(usernameOf(owner), "edit"));
	}

	@Test
	void listGivesAdminToTheOwnerWhenTheOwnerSharesWithEveryone() {
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertSharedWithEveryone(owner, key, "delete");

		Map<String, ListedAccess> listed = listedAccessOf(owner);

		assertThat(listed).as("the item of the owner")
			.containsEntry(key, new ListedAccess(usernameOf(owner), OWNER_ACCESS));
	}

	@Test
	void shareChangesTheLevelOfTheOneEntryForEveryoneWhenTheOwnerSharesWithEveryoneAgain() throws Exception {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		UserDocument ben = storeUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, ben.username(), "edit");
		assertSharedWithEveryone(owner, key, "view");

		MvcTestResult share = shareWithEveryone(owner, key, "delete");

		assertThat(share).as("the second share with everyone").hasStatusOk();
		String expected = accessJson(usernameOf(owner), entry(ben.username(), "edit"), everyoneEntry("delete"));
		JSONAssert.assertEquals("the response of the second share", expected, LoginRequests.bodyOf(share),
				JSONCompareMode.NON_EXTENSIBLE);
		JSONAssert.assertEquals("the read of the access", expected, accessOf(owner, key),
				JSONCompareMode.NON_EXTENSIBLE);
		assertThat(listedAccessOf(user)).as("the owner and the access level of each item of the list")
			.containsEntry(key, new ListedAccess(usernameOf(owner), "delete"));
	}

	@Test
	void shareRemovesTheEntryForEveryoneAndKeepsTheUserEntryWhenTheLevelIsNone() throws Exception {
		LoggedInUser owner = logInANewUser();
		UserDocument ben = storeUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, ben.username(), "edit");
		assertSharedWithEveryone(owner, key, "view");

		MvcTestResult removal = shareWithEveryone(owner, key, "none");

		assertThat(removal).as("the removal of the entry for everyone").hasStatusOk();
		String expected = accessJson(usernameOf(owner), entry(ben.username(), "edit"));
		JSONAssert.assertEquals("the response of the removal", expected, LoginRequests.bodyOf(removal),
				JSONCompareMode.STRICT);
		JSONAssert.assertEquals("the read of the access", expected, accessOf(owner, key), JSONCompareMode.STRICT);
	}

	@Test
	void readGivesInvokerNotFoundAndListHasNoItemWhenTheOwnerRemovesTheEntryForEveryone() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertSharedWithEveryone(owner, key, "view");
		assertThat(InvokerRequests.read(mvc, user.sessionJwt(), key)).as("the read before the removal")
			.hasStatusOk();
		assertSharedWithEveryone(owner, key, "none");

		MvcTestResult read = InvokerRequests.read(mvc, user.sessionJwt(), key);
		Map<String, ListedAccess> listed = listedAccessOf(user);

		LoginRequests.assertProblem(read, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(listed).as("the items of the list after the removal").doesNotContainKey(key);
	}

	@Test
	void shareChangesNothingWhenTheLevelForEveryoneIsNoneAndTheInvokerHasNoEntryForEveryone() throws Exception {
		LoggedInUser owner = logInANewUser();
		UserDocument ben = storeUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, ben.username(), "edit");
		String before = accessOf(owner, key);

		MvcTestResult removal = shareWithEveryone(owner, key, "none");

		assertThat(removal).as("the removal of an entry for everyone that does not exist").hasStatusOk();
		JSONAssert.assertEquals("the response of the removal", before, LoginRequests.bodyOf(removal),
				JSONCompareMode.STRICT);
		assertThat(accessOf(owner, key)).as("the read of the access").isEqualTo(before);
	}

	@Test
	void shareKeepsTheRevisionNumberWhenItSetsChangesAndRemovesTheEntryForEveryone() {
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		List<String> before = etagsOfTheRead(owner, key);
		assertThat(before).as("the header ETag of the new invoker").containsExactly("\"1\"");

		assertSharedWithEveryone(owner, key, "view");
		List<String> afterTheSet = etagsOfTheRead(owner, key);
		assertSharedWithEveryone(owner, key, "edit");
		List<String> afterTheChange = etagsOfTheRead(owner, key);
		assertSharedWithEveryone(owner, key, "none");
		List<String> afterTheRemoval = etagsOfTheRead(owner, key);

		assertThat(afterTheSet).as("the header ETag after the new entry for everyone").isEqualTo(before);
		assertThat(afterTheChange).as("the header ETag after the change of the entry for everyone").isEqualTo(before);
		assertThat(afterTheRemoval).as("the header ETag after the removal of the entry for everyone")
			.isEqualTo(before);
	}

	@Test
	void shareWritesOneInfoLineWithEveryoneAndTheUsernameOfTheSenderOnlyWhenItSetsTheEntryForEveryone(
			CapturedOutput output) {
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		int mark = output.getAll().length();

		assertSharedWithEveryone(owner, key, "view");

		assertThat(linesWithTheKey(output, mark, key)).as("the log lines of the share with everyone").singleElement()
			.satisfies(line -> assertThat(line).contains(" INFO ", usernameOf(owner))
				.containsPattern("\\beveryone\\b")
				.containsPattern("(?i)\\bview\\b")
				.doesNotContain(owner.userId()));
	}

	@Test
	void shareWritesOneLineWithTheNewLevelWhenItChangesAndWhenItRemovesTheEntryForEveryone(CapturedOutput output) {
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertSharedWithEveryone(owner, key, "view");

		int beforeTheChange = output.getAll().length();
		assertSharedWithEveryone(owner, key, "edit");
		List<String> changeLines = linesWithTheKey(output, beforeTheChange, key);
		int beforeTheRemoval = output.getAll().length();
		assertSharedWithEveryone(owner, key, "none");
		List<String> removalLines = linesWithTheKey(output, beforeTheRemoval, key);

		assertThat(changeLines).as("the log lines of the change of the entry for everyone").singleElement()
			.satisfies(line -> assertThat(line).contains(" INFO ", usernameOf(owner))
				.containsPattern("\\beveryone\\b")
				.containsPattern("(?i)\\bedit\\b")
				.doesNotContain(owner.userId()));
		assertThat(removalLines).as("the log lines of the removal of the entry for everyone").singleElement()
			.satisfies(line -> assertThat(line).contains(" INFO ", usernameOf(owner))
				.containsPattern("\\beveryone\\b")
				.containsPattern("(?i)\\bnone\\b")
				.doesNotContain(owner.userId()));
	}

	@Test
	void shareWritesNoLineWhenTheShareWithEveryoneChangesNothing(CapturedOutput output) {
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);

		int beforeTheRemoval = output.getAll().length();
		assertSharedWithEveryone(owner, key, "none");
		List<String> removalLines = linesWithTheKey(output, beforeTheRemoval, key);
		assertSharedWithEveryone(owner, key, "view");
		int beforeTheRepeat = output.getAll().length();
		assertSharedWithEveryone(owner, key, "view");
		List<String> repeatLines = linesWithTheKey(output, beforeTheRepeat, key);

		assertThat(removalLines).as("the log lines of the removal of an entry for everyone that does not exist")
			.isEmpty();
		assertThat(repeatLines).as("the log lines of a share with everyone at the same level").isEmpty();
	}

	private MvcTestResult shareWithEveryone(LoggedInUser sender, String key, String level) {
		return InvokerRequests.share(mvc, sender.sessionJwt(), key, InvokerRequests.shareWithEveryoneBody(level));
	}

	/** A share with everyone that must succeed. */
	private void assertSharedWithEveryone(LoggedInUser sender, String key, String level) {
		assertThat(shareWithEveryone(sender, key, level)).as("the share with everyone with the level %s", level)
			.hasStatusOk();
	}

	private MvcTestResult share(LoggedInUser sender, String key, String user, String level) {
		return InvokerRequests.share(mvc, sender.sessionJwt(), key, InvokerRequests.shareBody(user, level));
	}

	/** A share with 1 OpenCelium user that must succeed. */
	private void assertShared(LoggedInUser sender, String key, String user, String level) {
		assertThat(share(sender, key, user, level)).as("the share with a user with the level %s", level)
			.hasStatusOk();
	}

	/** The body of the read of the access by the OpenCelium user, which must succeed. */
	private String accessOf(LoggedInUser user, String key) {
		MvcTestResult access = InvokerRequests.readAccess(mvc, user.sessionJwt(), key);
		assertThat(access).as("the read of the access").hasStatusOk();
		return LoginRequests.bodyOf(access);
	}

	/** The owner and the access level of each item of the list of the OpenCelium user, by the invoker key. */
	private Map<String, ListedAccess> listedAccessOf(LoggedInUser user) {
		return InvokerRequests.listedAccessOf(InvokerRequests.list(mvc, user.sessionJwt()));
	}

	/** The values of the header {@code ETag} of a read of the invoker by its owner, which must succeed. */
	private List<String> etagsOfTheRead(LoggedInUser owner, String key) {
		MvcTestResult read = InvokerRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read).as("the read of the invoker").hasStatusOk();
		return read.getResponse().getHeaders(HttpHeaders.ETAG);
	}

	/** The lines of the log after the mark that hold the invoker key. */
	private static List<String> linesWithTheKey(CapturedOutput output, int mark, String key) {
		return output.getAll().substring(mark).lines().filter(line -> line.contains(key)).toList();
	}

	private LoggedInUser logInANewUser() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Stores an OpenCelium user of the self-host tenant without a role, with a username that no other case uses. */
	private UserDocument storeUser() {
		return UserFixture.aUserWithoutPassword("user" + randomHex()).storeIn(tenantRunner, documents);
	}

	/** The username of the OpenCelium user as the database holds it now, read without the tenant limit. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	/** The JSON form of the read of the access; the values must need no JSON escape. */
	private static String accessJson(String owner, String... entries) {
		return "{\"owner\": \"" + owner + "\", \"entries\": [" + String.join(", ", entries) + "]}";
	}

	/** The JSON form of the ACL entry of 1 OpenCelium user; the values must need no JSON escape. */
	private static String entry(String username, String level) {
		return "{\"user\": \"" + username + "\", \"level\": \"" + level + "\"}";
	}

	/** The JSON form of the ACL entry for each OpenCelium user of the tenant. */
	private static String everyoneEntry(String level) {
		return "{\"everyone\": true, \"level\": \"" + level + "\"}";
	}

	private static String randomHex() {
		return HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

}
