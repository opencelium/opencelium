package io.opencelium.core.invoker.access;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import org.bson.Document;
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
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An OpenCelium user with the access level {@code admin} sets, changes and removes the ACL entry of 1 OpenCelium user
 * of the tenant with {@code PUT /api/invokers/{key}/access} and the body {@code {"user": ..., "level": ...}}, without
 * the header {@code If-Match}. The owner has {@code admin}, and so has an OpenCelium user with an ACL entry
 * {@code admin}. The response has the status code 200 and the form of the read of the access: the username of the owner
 * and the ACL entries, each with only the username of its OpenCelium user. An invoker has 1 ACL entry or less for each
 * OpenCelium user, also when 1 share names the username and another the email. The level {@code none} removes the ACL
 * entry, and the removal of an ACL entry that does not exist changes nothing. A share does not change the revision
 * number, and it does not use the header {@code If-Match}: a share with another revision number in it succeeds.
 * <p>
 * The field {@code user} holds the username, which is case-sensitive, or the email, which is not. A locked OpenCelium
 * user gets the ACL entry. Core refuses with the status code 400 and a fixed message: an unknown username or email, also
 * of an OpenCelium user of another tenant, with {@code unknown-user}; a username that is the email of another
 * OpenCelium user with {@code ambiguous-user}; each request that names the owner, also with {@code none}, with
 * {@code owner-access-entry}; a body of another form with {@code invalid-access-request}. A refused share changes
 * nothing.
 * <p>
 * Each share that changes an ACL entry writes 1 log line at the log level INFO with the invoker key, the new access
 * level, the username of the sender and the username of the ACL entry, and with no user ID and no email. A share that
 * changes nothing writes no line. The invoker keys are random, so a line with the invoker key of a case belongs to that
 * case.
 * <p>
 * A refused request: an invoker key that no invoker has and an invoker without access give the same response, the
 * status code 404 with {@code invoker-not-found}. The access levels {@code view}, {@code edit} and {@code delete} get
 * the status code 403 with {@code access-denied}, at the read and at the share of the access. Core examines the access
 * first, then the form of the body, then the user: a sender without access gets 404 and a sender with {@code view}
 * gets 403 also for a wrong body or an unknown user. No OpenCelium user of the tests has the role {@code ADMIN}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class InvokerShareIntegrationTest {

	private static final String COLLECTION = "invokers";

	private static final String OTHER_TENANT = "tenant-a";

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerShareIntegrationTest.class, () -> dataDir);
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
	void shareGivesTheOwnerAndTheNewEntryWhenTheOwnerSharesTheInvokerWithAUser() throws Exception {
		LoggedInUser owner = logInANewUser();
		UserDocument ben = storeUser();
		String key = uploadAnInvoker(owner);

		MvcTestResult share = share(owner, key, ben.username(), "edit");

		assertThat(share).as("the share").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		JSONAssert.assertEquals("the owner and the ACL entries",
				accessJson(usernameOf(owner), entry(ben.username(), "edit")), LoginRequests.bodyOf(share),
				JSONCompareMode.STRICT);
	}

	@Test
	void readAccessGivesEachEntryAndTheOwnerWhenTheOwnerReadsAnInvokerWithEntries() throws Exception {
		LoggedInUser owner = logInANewUser();
		UserDocument ben = storeUser();
		UserDocument carl = storeUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, ben.username(), "edit");
		assertShared(owner, key, carl.username(), "view");

		MvcTestResult access = InvokerRequests.readAccess(mvc, owner.sessionJwt(), key);

		assertThat(access).as("the read of the access").hasStatusOk();
		JSONAssert.assertEquals("the owner and the ACL entries",
				accessJson(usernameOf(owner), entry(ben.username(), "edit"), entry(carl.username(), "view")),
				LoginRequests.bodyOf(access), JSONCompareMode.NON_EXTENSIBLE);
	}

	@Test
	void readAccessGivesTheEntriesAndTheOwnerWhenAUserWithAnAdminEntryReads() throws Exception {
		LoggedInUser owner = logInANewUser();
		LoggedInUser ben = logInANewUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, usernameOf(ben), "admin");

		MvcTestResult access = InvokerRequests.readAccess(mvc, ben.sessionJwt(), key);

		assertThat(access).as("the read of the access by the user with the entry admin").hasStatusOk();
		JSONAssert.assertEquals("the owner and the ACL entries",
				accessJson(usernameOf(owner), entry(usernameOf(ben), "admin")), LoginRequests.bodyOf(access),
				JSONCompareMode.STRICT);
	}

	@Test
	void readAccessShowsOnlyTheUsernameWhenTheShareNamesTheEmailOfTheUser() throws Exception {
		LoggedInUser owner = logInANewUser();
		String email = newEmail();
		UserDocument ben = storeUserWithEmail(email);
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, email, "view");

		MvcTestResult access = InvokerRequests.readAccess(mvc, owner.sessionJwt(), key);

		assertThat(access).as("the read of the access").hasStatusOk();
		String body = LoginRequests.bodyOf(access);
		JSONAssert.assertEquals("the owner and the ACL entries",
				accessJson(usernameOf(owner), entry(ben.username(), "view")), body, JSONCompareMode.STRICT);
		assertThat(body).as("the read of the access").doesNotContainIgnoringCase(email)
			.doesNotContain(ben.id(), owner.userId());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "edit", "delete" })
	void readAccessGivesAccessDeniedWhenTheEntryOfTheUserIsBelowAdmin(String level) {
		LoggedInUser owner = logInANewUser();
		LoggedInUser ben = logInANewUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, usernameOf(ben), level);

		MvcTestResult access = InvokerRequests.readAccess(mvc, ben.sessionJwt(), key);

		LoginRequests.assertProblem(access, HttpStatus.FORBIDDEN, "access-denied");
	}

	@Test
	void shareChangesTheLevelOfTheEntryWhenTheUserHasAnEntry() throws Exception {
		LoggedInUser owner = logInANewUser();
		UserDocument ben = storeUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, ben.username(), "edit");

		MvcTestResult share = share(owner, key, ben.username(), "view");

		assertThat(share).as("the second share").hasStatusOk();
		String expected = accessJson(usernameOf(owner), entry(ben.username(), "view"));
		JSONAssert.assertEquals("the response of the second share", expected, LoginRequests.bodyOf(share),
				JSONCompareMode.STRICT);
		JSONAssert.assertEquals("the read of the access", expected, accessOf(owner, key), JSONCompareMode.STRICT);
	}

	@Test
	void shareChangesTheEntryOfTheUserWhenTheSecondShareNamesTheEmailOfTheUser() throws Exception {
		LoggedInUser owner = logInANewUser();
		String email = newEmail();
		UserDocument ben = storeUserWithEmail(email);
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, ben.username(), "edit");

		MvcTestResult share = share(owner, key, email, "delete");

		assertThat(share).as("the share by the email").hasStatusOk();
		JSONAssert.assertEquals("the read of the access", accessJson(usernameOf(owner), entry(ben.username(), "delete")),
				accessOf(owner, key), JSONCompareMode.STRICT);
	}

	@Test
	void shareRemovesTheEntryWhenTheLevelIsNone() throws Exception {
		LoggedInUser owner = logInANewUser();
		UserDocument ben = storeUser();
		UserDocument carl = storeUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, ben.username(), "edit");
		assertShared(owner, key, carl.username(), "view");

		MvcTestResult removal = share(owner, key, ben.username(), "none");

		assertThat(removal).as("the removal").hasStatusOk();
		String expected = accessJson(usernameOf(owner), entry(carl.username(), "view"));
		JSONAssert.assertEquals("the response of the removal", expected, LoginRequests.bodyOf(removal),
				JSONCompareMode.STRICT);
		JSONAssert.assertEquals("the read of the access", expected, accessOf(owner, key), JSONCompareMode.STRICT);
	}

	@Test
	void shareChangesNothingWhenTheLevelIsNoneAndTheUserHasNoEntry() throws Exception {
		LoggedInUser owner = logInANewUser();
		UserDocument ben = storeUser();
		UserDocument carl = storeUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, ben.username(), "edit");

		MvcTestResult removal = share(owner, key, carl.username(), "none");

		assertThat(removal).as("the removal of an entry that does not exist").hasStatusOk();
		JSONAssert.assertEquals("the read of the access", accessJson(usernameOf(owner), entry(ben.username(), "edit")),
				accessOf(owner, key), JSONCompareMode.STRICT);
	}

	@Test
	void shareRemovesTheEntryOfAnotherAdminWhenAUserWithAnAdminEntrySetsNone() throws Exception {
		LoggedInUser owner = logInANewUser();
		LoggedInUser ben = logInANewUser();
		UserDocument carl = storeUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, usernameOf(ben), "admin");
		assertShared(owner, key, carl.username(), "admin");

		MvcTestResult removal = share(ben, key, carl.username(), "none");

		assertThat(removal).as("the removal of the other admin").hasStatusOk();
		JSONAssert.assertEquals("the read of the access", accessJson(usernameOf(owner), entry(usernameOf(ben), "admin")),
				accessOf(owner, key), JSONCompareMode.STRICT);
	}

	@Test
	void shareGivesOwnerAccessEntryAndChangesNothingWhenTheOwnerNamesItself() {
		LoggedInUser owner = logInANewUser();
		UserDocument ben = storeUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, ben.username(), "view");
		String before = accessOf(owner, key);

		MvcTestResult share = share(owner, key, usernameOf(owner), "edit");

		LoginRequests.assertProblem(share, HttpStatus.BAD_REQUEST, "owner-access-entry");
		assertThat(accessOf(owner, key)).as("the read of the access").isEqualTo(before);
	}

	@Test
	void shareGivesOwnerAccessEntryAndChangesNothingWhenAUserWithAnAdminEntryNamesTheEmailOfTheOwner() {
		String ownerEmail = newEmail();
		LoggedInUser owner = logInANewUserWithEmail(ownerEmail);
		LoggedInUser ben = logInANewUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, usernameOf(ben), "admin");
		String before = accessOf(owner, key);

		MvcTestResult share = share(ben, key, ownerEmail.toUpperCase(Locale.ROOT), "view");

		LoginRequests.assertProblem(share, HttpStatus.BAD_REQUEST, "owner-access-entry");
		assertThat(accessOf(owner, key)).as("the read of the access").isEqualTo(before);
	}

	@Test
	void shareGivesOwnerAccessEntryAndChangesNothingWhenAUserWithAnAdminEntrySetsNoneForTheOwner() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser ben = logInANewUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, usernameOf(ben), "admin");
		String before = accessOf(owner, key);

		MvcTestResult removal = share(ben, key, usernameOf(owner), "none");

		LoginRequests.assertProblem(removal, HttpStatus.BAD_REQUEST, "owner-access-entry");
		assertThat(accessOf(owner, key)).as("the read of the access").isEqualTo(before);
	}

	/**
	 * A fixed message does not repeat the text of the body, so 2 shares with 2 unknown texts on 1 invoker get the same
	 * body.
	 */
	@Test
	void shareGivesUnknownUserWithAFixedMessageWhenNoUserHasTheUsernameOrTheEmail() {
		LoggedInUser owner = logInANewUser();
		String key = uploadAnInvoker(owner);
		String before = accessOf(owner, key);
		String unknownUsername = "user" + randomHex();
		String unknownEmail = newEmail();

		MvcTestResult byUsername = share(owner, key, unknownUsername, "view");
		MvcTestResult byEmail = share(owner, key, unknownEmail, "view");

		LoginRequests.assertProblem(byUsername, HttpStatus.BAD_REQUEST, "unknown-user");
		LoginRequests.assertProblem(byEmail, HttpStatus.BAD_REQUEST, "unknown-user");
		assertThat(LoginRequests.bodyOf(byUsername)).as("the response to the unknown username")
			.doesNotContain(unknownUsername)
			.isEqualTo(LoginRequests.bodyOf(byEmail));
		assertThat(LoginRequests.bodyOf(byEmail)).as("the response to the unknown email")
			.doesNotContainIgnoringCase(unknownEmail);
		assertThat(accessOf(owner, key)).as("the read of the access").isEqualTo(before);
	}

	@Test
	void shareGivesUnknownUserWhenTheUserIsOfAnotherTenant() {
		LoggedInUser owner = logInANewUser();
		UserDocument userOfAnotherTenant = mongo.insert(new UserDocument(null, OTHER_TENANT, "user" + randomHex(),
				newEmail(), null, Set.of(), false, Instant.now()));
		String key = uploadAnInvoker(owner);
		String before = accessOf(owner, key);

		MvcTestResult byUsername = share(owner, key, userOfAnotherTenant.username(), "view");
		MvcTestResult byEmail = share(owner, key, userOfAnotherTenant.email(), "view");

		LoginRequests.assertProblem(byUsername, HttpStatus.BAD_REQUEST, "unknown-user");
		LoginRequests.assertProblem(byEmail, HttpStatus.BAD_REQUEST, "unknown-user");
		assertThat(accessOf(owner, key)).as("the read of the access").isEqualTo(before);
	}

	@Test
	void shareGivesUnknownUserWhenTheUsernameDiffersInCase() {
		LoggedInUser owner = logInANewUser();
		UserDocument ben = storeUser();
		String key = uploadAnInvoker(owner);
		String upperCase = ben.username().toUpperCase(Locale.ROOT);
		assertThat(upperCase).as("the username in upper case").isNotEqualTo(ben.username());

		MvcTestResult share = share(owner, key, upperCase, "view");

		LoginRequests.assertProblem(share, HttpStatus.BAD_REQUEST, "unknown-user");
	}

	@Test
	void shareSetsTheEntryWhenTheEmailDiffersInCase() throws Exception {
		LoggedInUser owner = logInANewUser();
		String email = newEmail();
		UserDocument ben = storeUserWithEmail(email);
		String key = uploadAnInvoker(owner);

		MvcTestResult share = share(owner, key, email.toUpperCase(Locale.ROOT), "edit");

		assertThat(share).as("the share by the email in upper case").hasStatusOk();
		JSONAssert.assertEquals("the read of the access", accessJson(usernameOf(owner), entry(ben.username(), "edit")),
				accessOf(owner, key), JSONCompareMode.STRICT);
	}

	@Test
	void shareSetsTheEntryWhenTheUserIsLocked() throws Exception {
		LoggedInUser owner = logInANewUser();
		UserDocument locked = UserFixture.aUserWithoutPassword("user" + randomHex()).locked().storeIn(tenantRunner,
				documents);
		String key = uploadAnInvoker(owner);

		MvcTestResult share = share(owner, key, locked.username(), "view");

		assertThat(share).as("the share with a locked user").hasStatusOk();
		JSONAssert.assertEquals("the read of the access",
				accessJson(usernameOf(owner), entry(locked.username(), "view")), accessOf(owner, key),
				JSONCompareMode.STRICT);
	}

	@Test
	void shareGivesAmbiguousUserAndChangesNothingWhenTheUsernameIsTheEmailOfAnotherUser() {
		LoggedInUser owner = logInANewUser();
		String text = newEmail();
		UserFixture.aUserWithoutPassword(text).storeIn(tenantRunner, documents);
		storeUserWithEmail(text);
		String key = uploadAnInvoker(owner);
		String before = accessOf(owner, key);

		MvcTestResult share = share(owner, key, text, "view");

		LoginRequests.assertProblem(share, HttpStatus.BAD_REQUEST, "ambiguous-user");
		assertThat(LoginRequests.bodyOf(share)).as("the response").doesNotContainIgnoringCase(text);
		assertThat(accessOf(owner, key)).as("the read of the access").isEqualTo(before);
	}

	@Test
	void shareSetsTheEntryWhenTheUsernameIsTheEmailOfTheSameUser() throws Exception {
		LoggedInUser owner = logInANewUser();
		String text = newEmail();
		UserFixture.aUserWithoutPassword(text).withEmail(text).storeIn(tenantRunner, documents);
		String key = uploadAnInvoker(owner);

		MvcTestResult share = share(owner, key, text, "view");

		assertThat(share).as("the share").hasStatusOk();
		JSONAssert.assertEquals("the read of the access", accessJson(usernameOf(owner), entry(text, "view")),
				accessOf(owner, key), JSONCompareMode.STRICT);
	}

	@Test
	void shareKeepsTheRevisionNumberWhenItSetsChangesAndRemovesAnEntry() {
		LoggedInUser owner = logInANewUser();
		UserDocument ben = storeUser();
		String key = uploadAnInvoker(owner);
		List<String> before = etagsOfTheRead(owner, key);
		assertThat(before).as("the header ETag of the new invoker").containsExactly("\"1\"");

		assertShared(owner, key, ben.username(), "edit");
		List<String> afterTheSet = etagsOfTheRead(owner, key);
		assertShared(owner, key, ben.username(), "view");
		List<String> afterTheChange = etagsOfTheRead(owner, key);
		assertShared(owner, key, ben.username(), "none");
		List<String> afterTheRemoval = etagsOfTheRead(owner, key);

		assertThat(afterTheSet).as("the header ETag after the new entry").isEqualTo(before);
		assertThat(afterTheChange).as("the header ETag after the change of the entry").isEqualTo(before);
		assertThat(afterTheRemoval).as("the header ETag after the removal of the entry").isEqualTo(before);
	}

	@Test
	void shareSetsTheEntryAndKeepsTheRevisionNumberWhenTheHeaderIfMatchHasAnotherRevisionNumber() throws Exception {
		LoggedInUser owner = logInANewUser();
		UserDocument ben = storeUser();
		String key = uploadAnInvoker(owner);
		assertThat(etagsOfTheRead(owner, key)).as("the header ETag of the new invoker").containsExactly("\"1\"");

		MvcTestResult share = InvokerRequests.share(mvc, owner.sessionJwt(), key, "\"7\"",
				InvokerRequests.shareBody(ben.username(), "edit"));

		assertThat(share).as("the share with the header If-Match \"7\"").hasStatusOk();
		JSONAssert.assertEquals("the read of the access", accessJson(usernameOf(owner), entry(ben.username(), "edit")),
				accessOf(owner, key), JSONCompareMode.STRICT);
		assertThat(etagsOfTheRead(owner, key)).as("the header ETag after the share").containsExactly("\"1\"");
	}

	@Test
	void shareWritesOneInfoLineWithTheKeyTheLevelAndTheUsernamesOnlyWhenItSetsAnEntry(CapturedOutput output) {
		LoggedInUser owner = logInANewUser();
		String email = newEmail();
		UserDocument ben = storeUserWithEmail(email);
		String key = uploadAnInvoker(owner);
		int mark = output.getAll().length();

		assertShared(owner, key, email.toUpperCase(Locale.ROOT), "edit");

		List<String> lines = linesWithTheKey(output, mark, key);
		assertThat(lines).as("the log lines of the share").hasSize(1);
		assertThat(lines.get(0)).as("the log line of the share")
			.contains(" INFO ", usernameOf(owner), ben.username())
			.containsPattern("(?i)\\bedit\\b")
			.doesNotContainIgnoringCase(email)
			.doesNotContain(ben.id(), owner.userId());
	}

	@Test
	void shareWritesOneLineWithTheNewLevelWhenItChangesAndWhenItRemovesAnEntry(CapturedOutput output) {
		LoggedInUser owner = logInANewUser();
		UserDocument ben = storeUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, ben.username(), "edit");

		int beforeTheChange = output.getAll().length();
		assertShared(owner, key, ben.username(), "view");
		List<String> changeLines = linesWithTheKey(output, beforeTheChange, key);
		int beforeTheRemoval = output.getAll().length();
		assertShared(owner, key, ben.username(), "none");
		List<String> removalLines = linesWithTheKey(output, beforeTheRemoval, key);

		assertThat(changeLines).as("the log lines of the change of the entry").singleElement()
			.satisfies(line -> assertThat(line).contains(" INFO ", usernameOf(owner), ben.username())
				.containsPattern("(?i)\\bview\\b")
				.doesNotContain(ben.id(), owner.userId()));
		assertThat(removalLines).as("the log lines of the removal of the entry").singleElement()
			.satisfies(line -> assertThat(line).contains(" INFO ", usernameOf(owner), ben.username())
				.containsPattern("(?i)\\bnone\\b")
				.doesNotContain(ben.id(), owner.userId()));
	}

	@Test
	void shareWritesTheUsernameOfTheSenderWhenAUserWithAnAdminEntryShares(CapturedOutput output) {
		LoggedInUser owner = logInANewUser();
		LoggedInUser ben = logInANewUser();
		UserDocument carl = storeUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, usernameOf(ben), "admin");
		int mark = output.getAll().length();

		assertShared(ben, key, carl.username(), "delete");

		assertThat(linesWithTheKey(output, mark, key)).as("the log lines of the share").singleElement()
			.satisfies(line -> assertThat(line).contains(" INFO ", usernameOf(ben), carl.username())
				.containsPattern("(?i)\\bdelete\\b")
				.doesNotContain(ben.userId(), carl.id(), owner.userId()));
	}

	@Test
	void shareWritesNoLineWhenItChangesNoEntry(CapturedOutput output) {
		LoggedInUser owner = logInANewUser();
		UserDocument ben = storeUser();
		UserDocument carl = storeUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, ben.username(), "edit");
		int mark = output.getAll().length();

		assertShared(owner, key, ben.username(), "edit");
		assertShared(owner, key, carl.username(), "none");

		assertThat(linesWithTheKey(output, mark, key)).as("the log lines of the shares that change nothing")
			.isEmpty();
	}

	@Test
	void shareGivesInvokerNotFoundWhenNoInvokerHasTheKey() {
		LoggedInUser user = logInANewUser();
		UserDocument ben = storeUser();

		MvcTestResult share = share(user, unknownKey(), ben.username(), "view");

		LoginRequests.assertProblem(share, HttpStatus.NOT_FOUND, "invoker-not-found");
	}

	/**
	 * The test compares the response to the other OpenCelium user with the response to the same invoker key after the
	 * invoker is gone, so that the 2 responses can be equal in each byte.
	 */
	@Test
	void shareGivesTheResponseOfAnUnknownKeyAndChangesNothingWhenTheSenderHasNoAccess() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser other = logInANewUser();
		UserDocument ben = storeUser();
		String key = uploadAnInvoker(owner);
		String before = accessOf(owner, key);

		MvcTestResult shareOfAnother = share(other, key, ben.username(), "view");

		LoginRequests.assertProblem(shareOfAnother, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(accessOf(owner, key)).as("the read of the access").isEqualTo(before);
		long removed = mongo.getCollection(COLLECTION).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed invoker").isEqualTo(1L);
		MvcTestResult shareOfUnknown = share(other, key, ben.username(), "view");
		LoginRequests.assertProblem(shareOfUnknown, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(shareOfAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(shareOfUnknown.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(shareOfAnother)).as("the body")
			.isEqualTo(LoginRequests.bodyOf(shareOfUnknown));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "edit", "delete" })
	void shareGivesAccessDeniedAndChangesNothingWhenTheEntryOfTheSenderIsBelowAdmin(String level) {
		LoggedInUser owner = logInANewUser();
		LoggedInUser ben = logInANewUser();
		UserDocument carl = storeUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, usernameOf(ben), level);
		String before = accessOf(owner, key);

		MvcTestResult share = share(ben, key, carl.username(), "view");

		LoginRequests.assertProblem(share, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(accessOf(owner, key)).as("the read of the access").isEqualTo(before);
	}

	/**
	 * Core examines the access before the body and the user, so a sender without access does not learn whether a
	 * username exists.
	 */
	@Test
	void shareGivesInvokerNotFoundAndChangesNothingWhenTheSenderHasNoAccessAndTheBodyOrTheUserIsWrong() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser other = logInANewUser();
		String key = uploadAnInvoker(owner);
		String before = accessOf(owner, key);

		MvcTestResult invalidBody = InvokerRequests.share(mvc, other.sessionJwt(), key, "{\"level\": \"view\"}");
		MvcTestResult unknownUser = share(other, key, "user" + randomHex(), "view");

		LoginRequests.assertProblem(invalidBody, HttpStatus.NOT_FOUND, "invoker-not-found");
		LoginRequests.assertProblem(unknownUser, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(accessOf(owner, key)).as("the read of the access").isEqualTo(before);
	}

	/** Core examines the access level before the body and the user. */
	@Test
	void shareGivesAccessDeniedAndChangesNothingWhenTheEntryOfTheSenderIsViewAndTheBodyOrTheUserIsWrong() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser ben = logInANewUser();
		String key = uploadAnInvoker(owner);
		assertShared(owner, key, usernameOf(ben), "view");
		String before = accessOf(owner, key);

		MvcTestResult unknownUser = share(ben, key, "user" + randomHex(), "view");
		MvcTestResult invalidBody = InvokerRequests.share(mvc, ben.sessionJwt(), key, "{\"level\": \"view\"}");

		LoginRequests.assertProblem(unknownUser, HttpStatus.FORBIDDEN, "access-denied");
		LoginRequests.assertProblem(invalidBody, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(accessOf(owner, key)).as("the read of the access").isEqualTo(before);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidBodies")
	void shareGivesInvalidAccessRequestAndChangesNothingWhenTheBodyIsNotOneUserAndOneLevel(String description,
			String body) {
		LoggedInUser owner = logInANewUser();
		String key = uploadAnInvoker(owner);
		String before = accessOf(owner, key);

		MvcTestResult share = InvokerRequests.share(mvc, owner.sessionJwt(), key, body.replace("{ben}",
				storeUser().username()));

		LoginRequests.assertProblem(share, HttpStatus.BAD_REQUEST, "invalid-access-request");
		assertThat(accessOf(owner, key)).as("the read of the access").isEqualTo(before);
	}

	/** The bodies name the username of a stored user in place of {@code {ben}}. */
	static Stream<Arguments> invalidBodies() {
		return Stream.of(arguments("the level execute", "{\"user\": \"{ben}\", \"level\": \"execute\"}"),
				arguments("no field level", "{\"user\": \"{ben}\"}"),
				arguments("no field user", "{\"level\": \"view\"}"),
				arguments("the field user and the field everyone",
						"{\"user\": \"{ben}\", \"everyone\": true, \"level\": \"view\"}"),
				arguments("a text that is not JSON", "user={ben}&level=view"));
	}

	private MvcTestResult share(LoggedInUser sender, String key, String user, String level) {
		return InvokerRequests.share(mvc, sender.sessionJwt(), key, InvokerRequests.shareBody(user, level));
	}

	/** A share that must succeed. */
	private void assertShared(LoggedInUser sender, String key, String user, String level) {
		assertThat(share(sender, key, user, level)).as("the share with the level %s", level).hasStatusOk();
	}

	/** The body of the read of the access by the OpenCelium user, which must succeed. */
	private String accessOf(LoggedInUser user, String key) {
		MvcTestResult access = InvokerRequests.readAccess(mvc, user.sessionJwt(), key);
		assertThat(access).as("the read of the access").hasStatusOk();
		return LoginRequests.bodyOf(access);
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

	/** Uploads the example invoker file for the owner and gives the invoker key of the new invoker. */
	private String uploadAnInvoker(LoggedInUser owner) {
		return InvokerRequests.keysOf(InvokerRequests.upload(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()))).get(0);
	}

	private LoggedInUser logInANewUser() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/**
	 * Stores a new OpenCelium user with the role {@code MEMBER}, with the email, a username and a password that no other
	 * test uses, and logs it in with the local login.
	 */
	private LoggedInUser logInANewUserWithEmail(String email) {
		String username = "user" + randomHex();
		String password = "Pw-" + UUID.randomUUID();
		UserDocument user = UserFixture.aUser(username, password).withEmail(email).withRoles(Roles.MEMBER)
			.storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the login of the user with the email").hasStatusOk();
		return new LoggedInUser(user.id(), LoginRequests.sessionJwtOf(login));
	}

	/** Stores an OpenCelium user of the self-host tenant without a role, with a username that no other case uses. */
	private UserDocument storeUser() {
		return UserFixture.aUserWithoutPassword("user" + randomHex()).storeIn(tenantRunner, documents);
	}

	/** Stores an OpenCelium user as {@link #storeUser()} does, with the email. */
	private UserDocument storeUserWithEmail(String email) {
		return UserFixture.aUserWithoutPassword("user" + randomHex()).withEmail(email).storeIn(tenantRunner,
				documents);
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

	/** An email in lower case that no other case uses. */
	private static String newEmail() {
		return "mail" + randomHex() + "@example.com";
	}

	private static String randomHex() {
		return HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

	/** An invoker key of the form of core that no invoker has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
