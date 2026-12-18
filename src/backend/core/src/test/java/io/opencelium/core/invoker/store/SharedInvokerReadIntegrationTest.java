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
import io.opencelium.core.testsupport.assertion.InvokerFileAssertions;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An OpenCelium user with an ACL entry on an invoker of another owner gets the invoker from the list
 * {@code GET /api/invokers}, the read {@code GET /api/invokers/{key}} and the download
 * {@code POST /api/invokers/download}. The owner sets the ACL entry with {@code PUT /api/invokers/{key}/access}.
 * <p>
 * The list has the own invokers of the OpenCelium user with {@code admin} in {@code access}, and each invoker with an
 * ACL entry for the OpenCelium user with the username of its owner in {@code owner} and the access level of the entry
 * in {@code access}. The own and the shared items have 1 order, the order of the invoker names, not case-sensitive. 2 or
 * more items can have the same invoker name and different owners. The read gives the JSON form of the invoker and its
 * revision number in the header {@code ETag}, as it gives them to the owner. The download of invoker keys gives the
 * file of a shared invoker as the file of an own invoker, and the download with {@code {"all": true}} gives the
 * invokers of the list in the order of the list: the own and the shared invokers, also when the OpenCelium user owns no
 * invoker.
 * <p>
 * Without an access level, a request that names the invoker gets the response of an invoker key that no invoker has:
 * the read and the download of 1 key, while another OpenCelium user has an ACL entry, and the download of a list of
 * invoker keys, whose field {@code keys} names only the key without access. After the owner sets {@code none} for the
 * ACL entry of an OpenCelium user, that OpenCelium user no longer has the invoker in the list, and the read and the
 * download give the status code 404. The OpenCelium users of the tests have the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class SharedInvokerReadIntegrationTest {

	private static final String COLLECTION = "invokers";

	/** The invoker name of {@link InvokerFiles#example()}. */
	private static final String DESK = "Example Desk";

	/** The invoker name of {@link InvokerFiles#paginationExample()}. */
	private static final String TRACKER = "Example Issue Tracker";

	private static final String XML_EXTENSION = ".xml";

	/** The file name of the download of 2 or more invokers. */
	private static final String ZIP_FILE_NAME = "invokers.zip";

	private static final MediaType ZIP = new MediaType("application", "zip");

	private static final String OWNER_ACCESS = "admin";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SharedInvokerReadIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/**
	 * The shared invoker {@value #DESK} comes before the own invoker {@value #TRACKER} by its invoker name, so the list
	 * has 1 order for the own and the shared items.
	 */
	@Test
	void listGivesTheSharedItemWithTheOwnerAndViewAndTheOwnItemWithAdminWhenTheOwnerSharesAtView()
			throws Exception {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String sharedKey = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, sharedKey, user, "view");
		String ownKey = InvokerChanges.upload(mvc, user, "tracker.xml", InvokerFiles.paginationExample());

		MvcTestResult list = InvokerRequests.list(mvc, user.sessionJwt());

		assertThat(list).as("the list").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		String expected = "[" + item(sharedKey, DESK, usernameOf(owner), "view") + ", "
				+ item(ownKey, TRACKER, usernameOf(user), OWNER_ACCESS) + "]";
		JSONAssert.assertEquals("the items of the list in the order of the invoker names", expected,
				LoginRequests.bodyOf(list), JSONCompareMode.STRICT);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "edit", "delete", "admin" })
	void listGivesTheLevelOfTheEntryAndReadGivesTheInvokerWhenTheOwnerSharesAtThatLevel(String level) {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, level);

		MvcTestResult list = InvokerRequests.list(mvc, user.sessionJwt());
		MvcTestResult read = InvokerRequests.read(mvc, user.sessionJwt(), key);

		assertThat(InvokerRequests.listedAccessOf(list)).as("the owner and the access level of each item of the list")
			.isEqualTo(Map.of(key, new ListedAccess(usernameOf(owner), level)));
		assertThat(read).as("the read with the entry %s", level).hasStatusOk();
	}

	@Test
	void listGivesEachItemWhenTheUserAndTwoOtherOwnersHaveAnInvokerWithTheSameName() {
		LoggedInUser user = logInANewUser();
		LoggedInUser owner = logInANewUser();
		LoggedInUser otherOwner = logInANewUser();
		String ownKey = InvokerChanges.uploadExample(mvc, user);
		String key = InvokerChanges.uploadExample(mvc, owner);
		String otherKey = InvokerChanges.uploadExample(mvc, otherOwner);
		assertShared(owner, key, user, "view");
		assertShared(otherOwner, otherKey, user, "edit");

		MvcTestResult list = InvokerRequests.list(mvc, user.sessionJwt());

		assertThat(InvokerRequests.listedAccessOf(list)).as("the owner and the access level of each item of the list")
			.isEqualTo(Map.of(ownKey, new ListedAccess(usernameOf(user), OWNER_ACCESS), key,
					new ListedAccess(usernameOf(owner), "view"), otherKey,
					new ListedAccess(usernameOf(otherOwner), "edit")));
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(list), "$[*].name"))
			.as("the invoker name of each item").containsExactly(DESK, DESK, DESK);
	}

	@Test
	void readGivesTheJsonFormAndTheRevisionNumberOfTheOwnerReadWhenTheUserHasAViewEntry() throws Exception {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, "view");
		InvokerChanges.Read readOfTheOwner = InvokerChanges.read(mvc, owner, key);

		MvcTestResult read = InvokerRequests.read(mvc, user.sessionJwt(), key);

		assertThat(read).as("the read with the entry view").hasStatusOk();
		JSONAssert.assertEquals("the JSON form of the read",
				InvokerChanges.withIcon(InvokerFiles.exampleJsonForm(), null), LoginRequests.bodyOf(read),
				JSONCompareMode.STRICT);
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the read")
			.containsExactly(readOfTheOwner.etag());
	}

	@Test
	void downloadGivesTheXmlFileWhenTheUserDownloadsTheKeyOfAnInvokerWithAViewEntry() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, "view");

		MvcTestResult download = InvokerRequests.download(mvc, user.sessionJwt(), key);

		assertXmlFile(download, DESK + XML_EXTENSION, InvokerFiles.example());
	}

	@Test
	void downloadGivesTheZipFileWithTheSharedAndTheOwnInvokerInTheOrderOfTheBodyWhenTheKeysNameBoth() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String sharedKey = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, sharedKey, user, "view");
		String ownKey = InvokerChanges.upload(mvc, user, "tracker.xml", InvokerFiles.paginationExample());

		MvcTestResult download = InvokerRequests.download(mvc, user.sessionJwt(), sharedKey, ownKey);

		Map<String, byte[]> entries = zipEntriesOf(download);
		assertThat(entries.keySet()).as("the file names of the entries, in their order")
			.containsExactly(DESK + XML_EXTENSION, TRACKER + XML_EXTENSION);
		InvokerFileAssertions.assertEqualContent("the entry of the shared invoker", bytes(InvokerFiles.example()),
				entries.get(DESK + XML_EXTENSION));
		InvokerFileAssertions.assertEqualContent("the entry of the own invoker",
				bytes(InvokerFiles.paginationExample()), entries.get(TRACKER + XML_EXTENSION));
	}

	/**
	 * A third owner has an invoker without an ACL entry for the OpenCelium user, so it is in no list of that user. The
	 * shared invoker {@value #DESK} comes before the own invoker {@value #TRACKER} by its invoker name, so the entries
	 * have the order of the list.
	 */
	@Test
	void downloadGivesTheInvokersOfTheListWithTheOwnAndTheSharedInvokerWhenTheBodyIsAllTrue() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		LoggedInUser otherOwner = logInANewUser();
		String sharedKey = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, sharedKey, user, "view");
		InvokerChanges.upload(mvc, user, "tracker.xml", InvokerFiles.paginationExample());
		InvokerChanges.upload(mvc, otherOwner, "token-desk.xml", InvokerFiles.authenticationExample());
		List<String> namesOfTheList = JsonPath.read(LoginRequests.bodyOf(InvokerRequests.list(mvc, user.sessionJwt())),
				"$[*].name");

		MvcTestResult download = InvokerRequests.downloadAll(mvc, user.sessionJwt());

		Map<String, byte[]> entries = zipEntriesOf(download);
		assertThat(entries.keySet()).as("the file names of the entries, in their order")
			.containsExactly(DESK + XML_EXTENSION, TRACKER + XML_EXTENSION)
			.containsExactlyElementsOf(namesOfTheList.stream().map(name -> name + XML_EXTENSION).toList());
		InvokerFileAssertions.assertEqualContent("the entry of the shared invoker", bytes(InvokerFiles.example()),
				entries.get(DESK + XML_EXTENSION));
		InvokerFileAssertions.assertEqualContent("the entry of the own invoker",
				bytes(InvokerFiles.paginationExample()), entries.get(TRACKER + XML_EXTENSION));
	}

	@Test
	void downloadGivesTheXmlFileOfTheSharedInvokerWhenTheBodyIsAllTrueAndTheUserOwnsNoInvoker() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, "view");

		MvcTestResult download = InvokerRequests.downloadAll(mvc, user.sessionJwt());

		assertXmlFile(download, DESK + XML_EXTENSION, InvokerFiles.example());
	}

	/**
	 * The test compares the download with the response to the same invoker keys after the invoker without access is
	 * gone, so that the 2 responses can be equal in each byte.
	 */
	@Test
	void downloadGivesInvokerNotFoundThatNamesOnlyTheKeyWithoutAccessWhenTheKeysAlsoNameAnOwnAndASharedInvoker() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		LoggedInUser otherOwner = logInANewUser();
		String ownKey = InvokerChanges.upload(mvc, user, "tracker.xml", InvokerFiles.paginationExample());
		String sharedKey = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, sharedKey, user, "view");
		String keyWithoutAccess = InvokerChanges.upload(mvc, otherOwner, "token-desk.xml",
				InvokerFiles.authenticationExample());

		MvcTestResult download = InvokerRequests.download(mvc, user.sessionJwt(), ownKey, sharedKey,
				keyWithoutAccess);

		LoginRequests.assertProblem(download, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(download), "$.keys"))
			.as("the keys of the response").containsExactly(keyWithoutAccess);
		removeInvoker(keyWithoutAccess);
		MvcTestResult downloadWithUnknown = InvokerRequests.download(mvc, user.sessionJwt(), ownKey, sharedKey,
				keyWithoutAccess);
		assertSameResponse(download, downloadWithUnknown);
	}

	/**
	 * Another OpenCelium user reads the invoker with an ACL entry first, so the invoker is shared. The test compares the
	 * read without access with a read of the same invoker key after the invoker is gone, so that the 2 responses can be
	 * equal in each byte.
	 */
	@Test
	void readGivesTheResponseOfAnUnknownKeyWhenTheUserHasNoEntryAndAnotherUserHasOne() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		LoggedInUser userWithAnEntry = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, userWithAnEntry, "view");
		assertThat(InvokerRequests.read(mvc, userWithAnEntry.sessionJwt(), key))
			.as("the read of the user with the entry view").hasStatusOk();

		MvcTestResult readWithoutAccess = InvokerRequests.read(mvc, user.sessionJwt(), key);

		LoginRequests.assertProblem(readWithoutAccess, HttpStatus.NOT_FOUND, "invoker-not-found");
		removeInvoker(key);
		MvcTestResult readOfUnknown = InvokerRequests.read(mvc, user.sessionJwt(), key);
		assertSameResponse(readWithoutAccess, readOfUnknown);
	}

	/**
	 * Another OpenCelium user downloads the invoker with an ACL entry first, so the invoker is shared. The test compares
	 * the download without access with a download of the same invoker key after the invoker is gone, so that the 2
	 * responses can be equal in each byte.
	 */
	@Test
	void downloadGivesTheResponseOfAnUnknownKeyWhenTheUserHasNoEntryAndAnotherUserHasOne() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		LoggedInUser userWithAnEntry = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, userWithAnEntry, "view");
		assertThat(InvokerRequests.download(mvc, userWithAnEntry.sessionJwt(), key))
			.as("the download of the user with the entry view").hasStatusOk();

		MvcTestResult downloadWithoutAccess = InvokerRequests.download(mvc, user.sessionJwt(), key);

		LoginRequests.assertProblem(downloadWithoutAccess, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(downloadWithoutAccess), "$.keys"))
			.as("the keys of the response").containsExactly(key);
		removeInvoker(key);
		MvcTestResult downloadOfUnknown = InvokerRequests.download(mvc, user.sessionJwt(), key);
		assertSameResponse(downloadWithoutAccess, downloadOfUnknown);
	}

	/** The user reads and lists the invoker before the removal, so the entry gave access. */
	@Test
	void readListAndDownloadNoLongerGiveTheInvokerWhenTheOwnerSetsNoneForTheEntryOfTheUser() {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String key = InvokerChanges.uploadExample(mvc, owner);
		assertShared(owner, key, user, "view");
		assertThat(InvokerRequests.read(mvc, user.sessionJwt(), key)).as("the read before the removal")
			.hasStatusOk();
		assertThat(InvokerRequests.listedAccessOf(InvokerRequests.list(mvc, user.sessionJwt())))
			.as("the items of the list before the removal").containsOnlyKeys(key);

		assertShared(owner, key, user, "none");

		MvcTestResult read = InvokerRequests.read(mvc, user.sessionJwt(), key);
		MvcTestResult list = InvokerRequests.list(mvc, user.sessionJwt());
		MvcTestResult download = InvokerRequests.download(mvc, user.sessionJwt(), key);
		LoginRequests.assertProblem(read, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(InvokerRequests.listedAccessOf(list)).as("the items of the list after the removal").isEmpty();
		LoginRequests.assertProblem(download, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(download), "$.keys"))
			.as("the keys of the download after the removal").containsExactly(key);
	}

	/** A share by the owner with the username of the OpenCelium user, which must succeed. */
	private void assertShared(LoggedInUser owner, String key, LoggedInUser user, String level) {
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareBody(usernameOf(user), level)))
			.as("the share with the level %s", level)
			.hasStatusOk();
	}

	/** Removes the stored invoker with the plain template, so that its invoker key is a key that no invoker has. */
	private void removeInvoker(String key) {
		long removed = mongo.getCollection(COLLECTION).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed invoker").isEqualTo(1L);
	}

	/** The 2 responses have the same status code, the same media type and the same body in each byte. */
	private static void assertSameResponse(MvcTestResult actual, MvcTestResult ofAnUnknownKey) {
		assertThat(actual.getResponse().getStatus()).as("the status code")
			.isEqualTo(ofAnUnknownKey.getResponse().getStatus());
		assertThat(actual.getResponse().getContentType()).as("the media type")
			.isEqualTo(ofAnUnknownKey.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(actual)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	/**
	 * The JSON text of an item of the list for an invoker of an example file without a description and without tags,
	 * with 2 operations; the values must need no JSON escape.
	 */
	private static String item(String key, String name, String owner, String access) {
		return "{ \"key\": \"" + key + "\", \"name\": \"" + name + "\", \"description\": null, \"tags\": [],"
				+ " \"operations\": 2, \"owner\": \"" + owner + "\", \"access\": \"" + access + "\", \"icon\": null }";
	}

	/**
	 * Asserts that the download is the XML file with the file name as an attachment, and that the file has equal
	 * content with the uploaded file.
	 */
	private static void assertXmlFile(MvcTestResult download, String fileName, String uploaded) {
		assertThat(download).as("the download").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_XML);
		assertThat(dispositionOf(download).isAttachment()).as("the download as an attachment").isTrue();
		assertThat(dispositionOf(download).getFilename()).as("the file name").isEqualTo(fileName);
		InvokerFileAssertions.assertEqualContent("the download", bytes(uploaded),
				download.getResponse().getContentAsByteArray());
	}

	/**
	 * Asserts that the download is the ZIP file {@value #ZIP_FILE_NAME} as an attachment, with the media type
	 * {@code application/zip}, and gives its entries by their file names, in the order of the ZIP file.
	 */
	private static Map<String, byte[]> zipEntriesOf(MvcTestResult download) {
		assertThat(download).as("the download").hasStatusOk().hasContentTypeCompatibleWith(ZIP);
		assertThat(dispositionOf(download).getFilename()).as("the file name").isEqualTo(ZIP_FILE_NAME);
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

	/** The header {@code Content-Disposition} of a download. */
	private static ContentDisposition dispositionOf(MvcTestResult download) {
		String header = download.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION);
		assertThat(header).as("the header %s", HttpHeaders.CONTENT_DISPOSITION).isNotNull();
		return ContentDisposition.parse(header);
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
