package io.opencelium.core.invoker.store;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.InvokerRequests.ListedAccess;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.assertion.InvokerFileAssertions;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The rule "tenant admin" gives an OpenCelium user with the role {@code ADMIN} of a self-host installation the access
 * level {@code admin} on each invoker of the tenant, so that the invokers of an OpenCelium user who leaves stay
 * available. The default admin of the setup has the role {@code ADMIN}. The other OpenCelium users of the tests have
 * the role {@code MEMBER}.
 * <p>
 * The list {@code GET /api/invokers?all=true} gives the tenant admin each invoker of the tenant, of each owner and also
 * without an ACL entry, each item with the username of its owner in {@code owner} and {@code admin} in
 * {@code access}. Another OpenCelium user gets the status code 403 with {@code access-denied}.
 * <p>
 * Without {@code all=true}, also with {@code all=false}, the list of the tenant admin has the items of the list of
 * each OpenCelium user: the own invokers, and each invoker with an ACL entry for that user or for each OpenCelium user
 * of the tenant. The item of each has the access level of the tenant admin, {@code admin}. An invoker of another owner
 * without such an entry is no item of that list, but the read gives it. The download with {@code {"all": true}} gives
 * the invokers of that list.
 * <p>
 * On an invoker of another owner without an ACL entry, the tenant admin reads the invoker, changes it with the header
 * {@code If-Match}, deletes it, deletes a list of such invokers, downloads 2 of them as 1 ZIP file, reads the owner
 * and the ACL entries, and sets an ACL entry. The change keeps the owner.
 * <p>
 * Each test starts without an invoker, because the default admin is the same OpenCelium user in each test of the class
 * and its lists and its downloads give each invoker that it can reach.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class TenantAdminInvokersIntegrationTest {

	private static final String COLLECTION = "invokers";

	/** The username of the default admin, the tenant admin of the tests. */
	private static final String ADMIN_USERNAME = SetupContext.DEFAULT_ADMIN_USERNAME;

	/** The invoker name of {@link InvokerFiles#example()}. */
	private static final String DESK = "Example Desk";

	/** The invoker name of {@link InvokerFiles#paginationExample()}. */
	private static final String TRACKER = "Example Issue Tracker";

	/** The invoker name of {@link InvokerFiles#authenticationExample()}. */
	private static final String TOKEN_DESK = "Example Token Desk";

	private static final String XML_EXTENSION = ".xml";

	/** The file name of the download of 2 or more invokers. */
	private static final String ZIP_FILE_NAME = "invokers.zip";

	/** The description that the change of the tenant admin gives. */
	private static final String NEW_DESCRIPTION = "The tickets of the help desk.";

	private static final String VIEW = "view";

	private static final String ADMIN = "admin";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TenantAdminInvokersIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeEach
	void removeEachInvoker() {
		mongo.getCollection(COLLECTION).deleteMany(new Document());
	}

	/**
	 * The tenant has an own invoker of the tenant admin, an invoker of another owner without an ACL entry, and an
	 * invoker of a third owner with an ACL entry {@code view} for the tenant admin.
	 */
	@Test
	void listWithAllTrueGivesEachInvokerOfTheTenantWithItsOwnerAndAdminWhenTheTenantAdminAsks() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		LoggedInUser owner = logInANewUser();
		LoggedInUser otherOwner = logInANewUser();
		String ownKey = uploadAsTheAdmin(admin, "tracker.xml", InvokerFiles.paginationExample());
		String unsharedKey = InvokerChanges.uploadExample(mvc, owner);
		String sharedKey = InvokerChanges.upload(mvc, otherOwner, "token-desk.xml",
				InvokerFiles.authenticationExample());
		assertShared(otherOwner.sessionJwt(), sharedKey, ADMIN_USERNAME, VIEW);

		MvcTestResult list = InvokerRequests.listWithQuery(mvc, admin, InvokerRequests.ALL_QUERY);

		assertThat(InvokerRequests.listedAccessOf(list)).as("the owner and the access level of each item of the list")
			.isEqualTo(Map.of(ownKey, new ListedAccess(ADMIN_USERNAME, ADMIN), unsharedKey,
					new ListedAccess(usernameOf(owner), ADMIN), sharedKey,
					new ListedAccess(usernameOf(otherOwner), ADMIN)));
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(list), "$[*].name"))
			.as("the invoker name of each item").containsExactlyInAnyOrder(TRACKER, DESK, TOKEN_DESK);
	}

	@Test
	void listWithAllTrueGivesAccessDeniedWhenAUserWithoutTheAdminRoleAsks() {
		LoggedInUser user = logInANewUser();
		InvokerChanges.uploadExample(mvc, user);

		MvcTestResult list = InvokerRequests.listWithQuery(mvc, user.sessionJwt(), InvokerRequests.ALL_QUERY);

		LoginRequests.assertProblem(list, HttpStatus.FORBIDDEN, "access-denied");
	}

	/**
	 * The tenant has an own invoker of the tenant admin, an invoker of another owner with an ACL entry {@code view} for
	 * the tenant admin, an invoker of a third owner with an ACL entry {@code view} for each OpenCelium user, and an
	 * invoker of that third owner without an ACL entry.
	 *
	 * @param query the query of the list: none, or {@code all=false}
	 */
	@ParameterizedTest(name = "query \"{0}\"")
	@ValueSource(strings = { "", "all=false" })
	void listWithoutAllTrueGivesTheOwnAndTheSharedInvokersWithAdminAndNoOtherInvokerWhenTheTenantAdminAsks(
			String query) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		LoggedInUser owner = logInANewUser();
		LoggedInUser otherOwner = logInANewUser();
		String ownKey = uploadAsTheAdmin(admin, "tracker.xml", InvokerFiles.paginationExample());
		String sharedKey = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner.sessionJwt(), sharedKey, ADMIN_USERNAME, VIEW);
		String everyoneKey = InvokerChanges.upload(mvc, otherOwner, "token-desk.xml",
				InvokerFiles.authenticationExample());
		assertThat(InvokerRequests.share(mvc, otherOwner.sessionJwt(), everyoneKey,
				InvokerRequests.shareWithEveryoneBody(VIEW)))
			.as("the share with everyone at view")
			.hasStatusOk();
		String unsharedKey = InvokerChanges.upload(mvc, otherOwner, "tracker.xml", InvokerFiles.paginationExample());

		MvcTestResult list = query.isEmpty() ? InvokerRequests.list(mvc, admin)
				: InvokerRequests.listWithQuery(mvc, admin, query);

		assertThat(InvokerRequests.listedAccessOf(list)).as("the owner and the access level of each item of the list")
			.doesNotContainKey(unsharedKey)
			.isEqualTo(Map.of(ownKey, new ListedAccess(ADMIN_USERNAME, ADMIN), sharedKey,
					new ListedAccess(usernameOf(owner), ADMIN), everyoneKey,
					new ListedAccess(usernameOf(otherOwner), ADMIN)));
	}

	/**
	 * The invoker of another owner has no ACL entry. The list and the read give it by 2 rules here: the list leaves it
	 * out, and the read gives it.
	 */
	@Test
	void listWithoutAllTrueLeavesOutAndReadGivesTheInvokerWhenTheTenantAdminAsksForAnUnsharedInvoker()
			throws Exception {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);

		MvcTestResult list = InvokerRequests.list(mvc, admin);
		MvcTestResult read = InvokerRequests.read(mvc, admin, key);

		assertThat(InvokerRequests.listedAccessOf(list)).as("the items of the list without all=true")
			.doesNotContainKey(key);
		assertThat(read).as("the read of the tenant admin").hasStatusOk();
		JSONAssert.assertEquals("the JSON form of the read",
				InvokerChanges.withIcon(InvokerFiles.exampleJsonForm(), null), LoginRequests.bodyOf(read),
				JSONCompareMode.STRICT);
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the read")
			.containsExactly("\"1\"");
	}

	@Test
	void patchGivesTheChangeAndKeepsTheOwnerWhenTheTenantAdminChangesAnInvokerOfAnotherOwnerWithoutAnEntry() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		String etag = InvokerChanges.read(mvc, owner, key).etag();

		MvcTestResult change = InvokerRequests.patch(mvc, admin, key, etag,
				"{\"description\": \"" + NEW_DESCRIPTION + "\"}");

		assertThat(change).as("the change of the tenant admin").hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly("\"2\"");
		InvokerChanges.Read readOfTheOwner = InvokerChanges.read(mvc, owner, key);
		assertThat(readOfTheOwner.etag()).as("the header ETag of the next read of the owner").isEqualTo("\"2\"");
		assertThat(JsonPath.<String>read(readOfTheOwner.body(), "$.description"))
			.as("the changed description in the read of the owner").isEqualTo(NEW_DESCRIPTION);
		assertThat(InvokerRequests.listedAccessOf(InvokerRequests.list(mvc, owner.sessionJwt())))
			.as("the item of the invoker in the list of the owner")
			.containsEntry(key, new ListedAccess(usernameOf(owner), ADMIN));
	}

	@Test
	void deleteGivesNoContentAndTheInvokerIsGoneWhenTheTenantAdminDeletesAnInvokerOfAnotherOwnerWithoutAnEntry() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);

		MvcTestResult delete = InvokerRequests.delete(mvc, admin, key);

		assertThat(delete).as("the delete of the tenant admin").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
	}

	@Test
	void deleteListGivesNoContentAndDeletesBothWhenTheTenantAdminDeletesInvokersOfTwoOtherOwnersWithoutAnEntry() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		LoggedInUser owner = logInANewUser();
		LoggedInUser otherOwner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		String otherKey = InvokerChanges.upload(mvc, otherOwner, "tracker.xml", InvokerFiles.paginationExample());

		MvcTestResult delete = InvokerRequests.deleteList(mvc, admin, key, otherKey);

		assertThat(delete).as("the delete of the list").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
		assertGone(otherOwner, otherKey);
	}

	@Test
	void readAccessGivesTheOwnerAndNoEntryWhenTheTenantAdminReadsTheAccessOfAnInvokerOfAnotherOwnerWithoutAnEntry()
			throws Exception {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		LoggedInUser owner = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);

		MvcTestResult access = InvokerRequests.readAccess(mvc, admin, key);

		assertThat(access).as("the read of the access by the tenant admin").hasStatusOk();
		JSONAssert.assertEquals("the owner and the ACL entries", accessJson(usernameOf(owner)),
				LoginRequests.bodyOf(access), JSONCompareMode.STRICT);
	}

	@Test
	void shareSetsTheEntryWhenTheTenantAdminSharesAnInvokerOfAnotherOwnerWithoutAnEntry() throws Exception {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		LoggedInUser owner = logInANewUser();
		LoggedInUser ben = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);

		MvcTestResult share = InvokerRequests.share(mvc, admin, key,
				InvokerRequests.shareBody(usernameOf(ben), VIEW));

		assertThat(share).as("the share of the tenant admin").hasStatusOk();
		JSONAssert.assertEquals("the owner and the ACL entries after the share",
				accessJson(usernameOf(owner), entry(usernameOf(ben), VIEW)), LoginRequests.bodyOf(share),
				JSONCompareMode.STRICT);
		assertThat(InvokerRequests.read(mvc, ben.sessionJwt(), key)).as("the read of the user of the new entry")
			.hasStatusOk();
	}

	/**
	 * The ZIP file streams in the request thread and reads each invoker when it reaches its file, so the rule applies
	 * also while the files are read.
	 */
	@Test
	void downloadGivesTheZipFileWhenTheTenantAdminDownloadsTheKeysOfTwoInvokersOfAnotherOwnerWithoutAnEntry() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		LoggedInUser owner = logInANewUser();
		String deskKey = InvokerChanges.uploadExample(mvc, owner);
		String trackerKey = InvokerChanges.upload(mvc, owner, "tracker.xml", InvokerFiles.paginationExample());

		MvcTestResult download = InvokerRequests.download(mvc, admin, trackerKey, deskKey);

		Map<String, byte[]> entries = zipEntriesOf(download);
		assertThat(entries.keySet()).as("the file names of the entries, in the order of the body")
			.containsExactly(TRACKER + XML_EXTENSION, DESK + XML_EXTENSION);
		InvokerFileAssertions.assertEqualContent("the entry of " + TRACKER, bytes(InvokerFiles.paginationExample()),
				entries.get(TRACKER + XML_EXTENSION));
		InvokerFileAssertions.assertEqualContent("the entry of " + DESK, bytes(InvokerFiles.example()),
				entries.get(DESK + XML_EXTENSION));
	}

	/**
	 * The tenant has an own invoker of the tenant admin, an invoker of another owner with an ACL entry {@code view} for
	 * the tenant admin, and an invoker of a third owner without an ACL entry. The shared invoker {@value #DESK} comes
	 * before the own invoker {@value #TRACKER} by its invoker name.
	 */
	@Test
	void downloadGivesTheInvokersOfTheListWithoutAllTrueWhenTheTenantAdminSendsTheBodyAllTrue() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		LoggedInUser owner = logInANewUser();
		LoggedInUser otherOwner = logInANewUser();
		uploadAsTheAdmin(admin, "tracker.xml", InvokerFiles.paginationExample());
		String sharedKey = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner.sessionJwt(), sharedKey, ADMIN_USERNAME, VIEW);
		InvokerChanges.upload(mvc, otherOwner, "token-desk.xml", InvokerFiles.authenticationExample());

		MvcTestResult download = InvokerRequests.downloadAll(mvc, admin);

		Map<String, byte[]> entries = zipEntriesOf(download);
		assertThat(entries.keySet()).as("the file names of the entries, in their order")
			.containsExactly(DESK + XML_EXTENSION, TRACKER + XML_EXTENSION);
		InvokerFileAssertions.assertEqualContent("the entry of the shared invoker", bytes(InvokerFiles.example()),
				entries.get(DESK + XML_EXTENSION));
		InvokerFileAssertions.assertEqualContent("the entry of the own invoker",
				bytes(InvokerFiles.paginationExample()), entries.get(TRACKER + XML_EXTENSION));
	}

	/** Uploads 1 invoker file for the tenant admin, which must give 1 invoker, and gives its invoker key. */
	private String uploadAsTheAdmin(String admin, String fileName, String file) {
		List<String> keys = InvokerRequests
			.keysOf(InvokerRequests.upload(mvc, admin, InvokerRequests.xmlFile(fileName, file)));
		assertThat(keys).as("the invoker keys of the upload of the tenant admin").hasSize(1);
		return keys.get(0);
	}

	/** A share with the username, which must succeed. */
	private void assertShared(String sessionJwt, String key, String username, String level) {
		assertThat(InvokerRequests.share(mvc, sessionJwt, key, InvokerRequests.shareBody(username, level)))
			.as("the share with %s at %s", username, level)
			.hasStatusOk();
	}

	/** The read of the owner gives 404, and the database has no document with the invoker key. */
	private void assertGone(LoggedInUser owner, String key) {
		LoginRequests.assertProblem(InvokerRequests.read(mvc, owner.sessionJwt(), key), HttpStatus.NOT_FOUND,
				"invoker-not-found");
		assertThat(mongo.getCollection(COLLECTION).countDocuments(new Document("_id", key)))
			.as("the stored documents of the deleted invoker").isZero();
	}

	/** The JSON form of the owner and the ACL entries; the values must need no JSON escape. */
	private static String accessJson(String owner, String... entries) {
		return "{\"owner\": \"" + owner + "\", \"entries\": [" + String.join(", ", entries) + "]}";
	}

	/** The JSON form of the ACL entry of 1 OpenCelium user; the values must need no JSON escape. */
	private static String entry(String username, String level) {
		return "{\"user\": \"" + username + "\", \"level\": \"" + level + "\"}";
	}

	/**
	 * Asserts that the download is the ZIP file {@value #ZIP_FILE_NAME} as an attachment, and gives its entries by their
	 * file names, in the order of the ZIP file.
	 */
	private static Map<String, byte[]> zipEntriesOf(MvcTestResult download) {
		assertThat(download).as("the download").hasStatusOk();
		String header = download.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION);
		assertThat(header).as("the header %s", HttpHeaders.CONTENT_DISPOSITION).isNotNull();
		assertThat(ContentDisposition.parse(header).getFilename()).as("the file name").isEqualTo(ZIP_FILE_NAME);
		Map<String, byte[]> entries = new LinkedHashMap<>();
		try (ZipInputStream zip = new ZipInputStream(
				new ByteArrayInputStream(download.getResponse().getContentAsByteArray()), StandardCharsets.UTF_8)) {
			for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				assertThat(entries).as("the entries before %s", entry.getName()).doesNotContainKey(entry.getName());
				entries.put(entry.getName(), zip.readAllBytes());
			}
		}
		catch (IOException unreadable) {
			throw new AssertionError("The download is no readable ZIP file.", unreadable);
		}
		return entries;
	}

	private static byte[] bytes(String file) {
		return file.getBytes(StandardCharsets.UTF_8);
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
