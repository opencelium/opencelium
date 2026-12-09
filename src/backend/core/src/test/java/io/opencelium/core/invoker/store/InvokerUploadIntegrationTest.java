package io.opencelium.core.invoker.store;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockPart;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.ZipFiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An OpenCelium user uploads valid invoker files to {@code POST /api/invokers} as a multipart request. The upload
 * result has the status code 200 and 1 item for each file, in the order of the upload. The item of a valid file has
 * the file name, the invoker name, a new invoker key and the result {@code created}, and nothing more. Core keeps each
 * invoker as a document of the collection {@code invokers}: the invoker key is its ID, the OpenCelium user is its
 * owner, the revision is 1, the ACL is empty, and the tenant is the current tenant. An invoker key is a random value of
 * 128 bits in base64url, so 2 invokers never get 1 invoker key. The upload reads each file part of the request,
 * whatever its name. No log line holds a text of a file at the upload and at the read of the invoker, also with the
 * log of the web layer at the level TRACE and the log of the data access of Spring and of core at the level DEBUG, as
 * an operator can set them.
 * <p>
 * An incorrect file does not stop the upload: its item has the result {@code invalid} and the errors in the form of
 * the check result, and core keeps the valid files. A file larger than the limit of the setting
 * {@code invokers.max-size-mb} gets exactly 1 error {@code invoker-too-large}, without a line number and without an
 * element path. No log line holds a text of an incorrect file. An upload that breaks a limit of the request gets its
 * error response, and core keeps no invoker of it: a part that is not a file gives {@code upload-file-mix}, a multipart
 * request without a file gives {@code invoker-file-count}, and a request that is not multipart gives
 * {@code unsupported-media-type}.
 * <p>
 * An upload of 1 ZIP file gives 1 item for each invoker file in it, in the order of the entries, with the path of the
 * entry as the file name, and core keeps exactly these invokers: the entries in {@code __MACOSX}, the hidden entries,
 * the folder entries, the entries with another extension and a ZIP file in the ZIP file give no item. An upload that
 * breaks a limit of a ZIP file gets its error response, and core keeps none of the valid invoker files in it: entries
 * that unpack to more than 50 MB give {@code upload-too-large}; 101 invoker files or none give
 * {@code invoker-file-count}; an XML file with a ZIP file and 2 ZIP files give {@code upload-file-mix}; a damaged and an
 * encrypted ZIP file, and a part with a ZIP file name that is not a ZIP file, give {@code zip-unreadable}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerUploadIntegrationTest {

	private static final String COLLECTION = "invokers";

	/**
	 * The log of the web layer of Spring. At the level TRACE it writes the whole text form of each request body and
	 * each response body, and at DEBUG only its first 100 characters, so the test sets TRACE.
	 */
	private static final String WEB_LOGGER = "org.springframework.web";

	/**
	 * The loggers that an operator sets to DEBUG to follow a request: none of them may show a text of a file. The log
	 * of the MongoDB driver is not in the list: at DEBUG the driver writes each command document that it sends, so also
	 * each stored invoker, and core sets no limit for the length of a document in these lines.
	 */
	private static final List<String> DEBUG_LOGGERS = List.of("org.springframework.data.mongodb", "io.opencelium");

	/** A base64url text of 16 bytes: 22 characters, with or without the padding. */
	private static final String KEY_FORM = "[A-Za-z0-9_-]{22}(==)?";

	private static final int KEY_BYTES = 16;

	private static final String MAX_SIZE = "invokers.max-size-mb";

	/** 1 MB of the setting {@value #MAX_SIZE}. */
	private static final int MB = 1_048_576;

	private static final MediaType ZIP = MediaType.parseMediaType("application/zip");

	/** The largest number of invoker files in 1 upload. */
	private static final int MAX_FILES = 100;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerUploadIntegrationTest.class, () -> dataDir);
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
	void uploadGivesCreatedAndANewInvokerKeyForEachFileInTheOrderOfTheUploadWhenTwoValidFilesArriveInTwoParts()
			throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("files", "every-part.xml", InvokerFiles.eachPart("")),
				InvokerRequests.xmlFile("invoker", "desk.xml", InvokerFiles.example()));

		assertThat(upload).hasStatusOk();
		List<String> keys = InvokerRequests.keysOf(upload);
		assertThat(keys).as("the invoker keys").hasSize(2).doesNotHaveDuplicates()
			.allSatisfy(InvokerUploadIntegrationTest::assertKeyForm);
		String expected = "[" + UploadItems.created("every-part.xml", keys.get(0), "Every Part Desk") + ", "
				+ UploadItems.created("desk.xml", keys.get(1), "Example Desk") + "]";
		JSONAssert.assertEquals(expected, LoginRequests.bodyOf(upload), JSONCompareMode.STRICT);
	}

	@Test
	void uploadKeepsEachInvokerWithTheOpenCeliumUserAsItsOwnerWhenTheFilesAreValid() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()),
				InvokerRequests.xmlFile("tracker.xml", InvokerFiles.paginationExample()));

		List<String> keys = InvokerRequests.keysOf(upload);
		Map<String, String> names = new LinkedHashMap<>();
		names.put(keys.get(0), "Example Desk");
		names.put(keys.get(1), "Example Issue Tracker");
		names.forEach((key, name) -> {
			Document stored = mongo.getCollection(COLLECTION).find(new Document("_id", key)).first();
			assertThat(stored).as("the document of the invoker key %s", key).isNotNull();
			assertThat(stored.get("owner")).as("the owner").isEqualTo(user.userId());
			assertThat(stored.get("tenantId")).as("the tenant").isEqualTo(TenantId.SELF_HOST.value());
			assertThat(stored.get("name")).as("the invoker name").isEqualTo(name);
			assertThat(stored.get("revision")).as("the revision").isInstanceOf(Number.class);
			assertThat(((Number) stored.get("revision")).longValue()).as("the revision").isEqualTo(1L);
			assertThat(stored.getList("acl", Object.class)).as("the ACL entries").isEmpty();
			assertThat(stored.get("invoker")).as("the parts of the invoker").isInstanceOf(Map.class);
		});
	}

	@Test
	void uploadGivesInvalidWithTheErrorsAndKeepsOnlyTheValidFileWhenOneFileHasACheckError() throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("broken.xml", InvokerFiles.withWrongEndTag("description")),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()));

		assertThat(upload).hasStatusOk();
		String body = LoginRequests.bodyOf(upload);
		JSONAssert.assertEquals("[{ \"file\": \"broken.xml\", \"result\": \"invalid\" },"
				+ " { \"file\": \"desk.xml\", \"name\": \"Example Desk\", \"result\": \"created\" }]", body,
				JSONCompareMode.LENIENT);
		Map<String, Object> invalid = JsonPath.read(body, "$[0]");
		assertThat(invalid).as("the item of the incorrect file").doesNotContainKeys("key", "name");
		List<Map<String, Object>> errors = JsonPath.read(body, "$[0].errors");
		assertThat(errors).as("the errors of the incorrect file").isNotEmpty()
			.allSatisfy(error -> assertThat(error).containsKeys("line", "code", "message"));
		assertThat(mongo.getCollection(COLLECTION).countDocuments(new Document("owner", user.userId())))
			.as("the kept invokers of the user").isEqualTo(1L);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void uploadAndReadWriteNoTextOfTheFileToTheLogWhenTheWebLogIsAtTraceAndTheDataAccessAndCoreLogsAreAtDebug(
			CapturedOutput output) {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String marker = InvokerFiles.marker();

		MvcTestResult read = withTheLogsAtTraceAndDebug(() -> {
			MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(),
					InvokerRequests.xmlFile("every-part.xml", InvokerFiles.eachPart(marker)));
			List<String> keys = InvokerRequests.keysOf(upload);
			assertThat(keys).as("the invoker keys").hasSize(1);
			return InvokerRequests.read(mvc, user.sessionJwt(), keys.get(0));
		});

		assertThat(read).as("the read of the owner").hasStatusOk();
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/** The file of exactly 1 MB is at the limit and not above it, so core keeps it. */
	@Test
	void uploadGivesInvalidWithOnlyInvokerTooLargeAndKeepsTheFileAtTheLimitWhenOneFileIsLargerThanTheLimitOfTheSetting()
			throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		MvcTestResult upload;
		try {
			changeTheLimitTo1Mb(admin);
			upload = InvokerRequests.upload(mvc, user.sessionJwt(),
					xmlFile("big.xml", InvokerFiles.exampleOfSize(MB + 1)),
					xmlFile("exact.xml", InvokerFiles.exampleOfSize(MB)));
		}
		finally {
			resetTheLimit(admin);
		}

		assertThat(upload).hasStatusOk();
		String body = LoginRequests.bodyOf(upload);
		String key = JsonPath.read(body, "$[1].key");
		JSONAssert.assertEquals("[" + UploadItems.tooLarge("big.xml") + ", "
				+ UploadItems.created("exact.xml", key, "Example Desk") + "]", body, JSONCompareMode.STRICT);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isEqualTo(1L);
	}

	/**
	 * The marker is the name of the element with the wrong end tag, so the XML parser names it in the message of its
	 * error, and it is in each free text of the file above the limit.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void uploadWritesNoTextOfTheFilesToTheLogWhenOneFileHasACheckErrorAndOneIsLargerThanTheLimitOfTheSetting(
			CapturedOutput output) throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String marker = InvokerFiles.marker();
		MvcTestResult upload;
		try {
			changeTheLimitTo1Mb(admin);
			upload = withTheLogsAtTraceAndDebug(() -> InvokerRequests.upload(mvc, user.sessionJwt(),
					InvokerRequests.xmlFile("broken.xml", InvokerFiles.withWrongEndTag(marker)),
					xmlFile("big.xml", InvokerFiles.ofSize(InvokerFiles.eachPart(marker), MB + 1))));
		}
		finally {
			resetTheLimit(admin);
		}

		assertThat(upload).hasStatusOk();
		JSONAssert.assertEquals("[{ \"file\": \"broken.xml\", \"result\": \"invalid\" }, "
				+ UploadItems.tooLarge("big.xml") + "]", LoginRequests.bodyOf(upload), JSONCompareMode.LENIENT);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	@Test
	void uploadGivesUploadFileMixAndKeepsNothingWhenAPartIsNotAFile() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()),
				new MockPart("note", "a form field".getBytes(StandardCharsets.UTF_8)));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "upload-file-mix");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	@Test
	void uploadGivesInvokerFileCountWhenTheMultipartRequestHasNoFile() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult upload = mvc.post().uri(InvokerRequests.PATH).multipart()
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + user.sessionJwt()).exchange();

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "invoker-file-count");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	@Test
	void uploadGivesUnsupportedMediaTypeAndKeepsNothingWhenTheBodyIsAnXmlFileAndNotAMultipartRequest() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult upload = mvc.post().uri(InvokerRequests.PATH)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + user.sessionJwt()).contentType(MediaType.APPLICATION_XML)
			.content(InvokerFiles.example().getBytes(StandardCharsets.UTF_8)).exchange();

		LoginRequests.assertProblem(upload, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	/**
	 * Each skipped entry holds a valid invoker file with its own invoker name, so an item or a kept invoker of a skipped
	 * entry shows.
	 */
	@Test
	void uploadGivesCreatedWithThePathForEachInvokerFileInTheOrderOfTheEntriesAndKeepsOnlyThemWhenTheUploadIsAZipFile()
			throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		byte[] inner = ZipFiles.zip().entry("inner.xml", desk("Inner")).bytes();
		byte[] zip = ZipFiles.zip()
			.folder("jira/")
			.entry("jira/jira.xml", desk("Jira"))
			.entry("readme.txt", desk("Text"))
			.entry(".desk.xml", desk("Hidden"))
			.entry("jira/.cache/jira.xml", desk("In Hidden Folder"))
			.entry("nested/inner.zip", inner)
			.entry("desks/support/desk.xml", desk("Support"))
			.folder("__MACOSX/")
			.entry("__MACOSX/jira/._jira.xml", desk("Finder"))
			.entry("tracker.xml", desk("Tracker"))
			.bytes();

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(), zipFile("invokers.zip", zip));

		assertThat(upload).hasStatusOk();
		List<String> keys = InvokerRequests.keysOf(upload);
		assertThat(keys).as("the invoker keys").hasSize(3).doesNotHaveDuplicates();
		String expected = "[" + UploadItems.created("jira/jira.xml", keys.get(0), "Example Desk Jira") + ", "
				+ UploadItems.created("desks/support/desk.xml", keys.get(1), "Example Desk Support") + ", "
				+ UploadItems.created("tracker.xml", keys.get(2), "Example Desk Tracker") + "]";
		JSONAssert.assertEquals(expected, LoginRequests.bodyOf(upload), JSONCompareMode.STRICT);
		List<String> kept = new ArrayList<>();
		mongo.getCollection(COLLECTION).find(new Document("owner", user.userId()))
			.forEach(stored -> kept.add(stored.getString("name")));
		assertThat(kept).as("the invoker names of the kept invokers")
			.containsExactlyInAnyOrder("Example Desk Jira", "Example Desk Support", "Example Desk Tracker");
	}

	/**
	 * The entry unpacks to 30 MB, which is above the limit of the setting, 10 MB by default, and below the 50 MB of
	 * all entries. The ZIP file is small, because the entry has only zero bytes.
	 */
	@Test
	void uploadGivesInvalidWithOnlyInvokerTooLargeForTheLargeEntryAndKeepsOnlyTheValidFileWhenTheZipFileHasAnEntryAbove10Mb()
			throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		byte[] zip = ZipFiles.zip().zeros("big/big.xml", 30L * MB).entry("desk.xml", desk("Desk")).bytes();

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(), zipFile("invokers.zip", zip));

		assertThat(upload).hasStatusOk();
		String body = LoginRequests.bodyOf(upload);
		String key = JsonPath.read(body, "$[1].key");
		JSONAssert.assertEquals("[" + UploadItems.tooLarge("big/big.xml") + ", "
				+ UploadItems.created("desk.xml", key, "Example Desk Desk") + "]", body, JSONCompareMode.STRICT);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isEqualTo(1L);
	}

	/** The skipped entry of zero bytes makes the unpacked size of all entries 1 byte larger than 50 MB. */
	@Test
	void uploadGivesUploadTooLargeAndKeepsNothingWhenTheEntriesOfTheZipFileUnpackToMoreThan50Mb() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String desk = desk("Desk");
		byte[] zip = ZipFiles.zip()
			.entry("desk.xml", desk)
			.zeros("padding.bin", 50L * MB - desk.getBytes(StandardCharsets.UTF_8).length + 1)
			.bytes();

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(), zipFile("invokers.zip", zip));

		LoginRequests.assertProblem(upload, HttpStatus.CONTENT_TOO_LARGE, "upload-too-large");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	@Test
	void uploadGivesInvokerFileCountAndKeepsNothingWhenTheZipFileHas101InvokerFiles() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ZipFiles.Builder builder = ZipFiles.zip();
		for (int number = 1; number <= MAX_FILES + 1; number++) {
			builder.entry("desks/desk-" + number + ".xml", desk(String.valueOf(number)));
		}

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(), zipFile("invokers.zip", builder.bytes()));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "invoker-file-count");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	@Test
	void uploadGivesInvokerFileCountAndKeepsNothingWhenTheZipFileHasOnlyEntriesToSkip() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		byte[] zip = ZipFiles.zip()
			.entry("readme.txt", desk("Text"))
			.entry("__MACOSX/._desk.xml", desk("Finder"))
			.entry("jira/.jira.xml", desk("Hidden"))
			.bytes();

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(), zipFile("invokers.zip", zip));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "invoker-file-count");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	@Test
	void uploadGivesUploadFileMixAndKeepsNothingWhenTheRequestHasAnXmlFileAndAZipFile() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		byte[] zip = ZipFiles.zip().entry("jira/jira.xml", desk("Jira")).bytes();

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", desk("Desk")), zipFile("invokers.zip", zip));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "upload-file-mix");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	@Test
	void uploadGivesUploadFileMixAndKeepsNothingWhenTheRequestHasTwoZipFiles() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		byte[] first = ZipFiles.zip().entry("jira/jira.xml", desk("Jira")).bytes();
		byte[] second = ZipFiles.zip().entry("desk.xml", desk("Desk")).bytes();

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(), zipFile("first.zip", first),
				zipFile("second.zip", second));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "upload-file-mix");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	/** The ZIP file ends in the compressed data of its second entry, after a whole valid first entry. */
	@Test
	void uploadGivesZipUnreadableAndKeepsNothingWhenTheZipFileIsDamaged() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		byte[] zip = ZipFiles.zip()
			.entry("desk.xml", desk("Desk"))
			.entry("jira/jira.xml", desk("Jira"))
			.bytes();

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(),
				zipFile("invokers.zip", ZipFiles.cutInEntry(zip, "jira/jira.xml")));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "zip-unreadable");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	/** The first entry is a plain valid invoker file, and the second entry is encrypted. */
	@Test
	void uploadGivesZipUnreadableAndKeepsNothingWhenAnEntryOfTheZipFileIsEncrypted() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		byte[] zip = ZipFiles.zip()
			.entry("desk.xml", desk("Desk"))
			.entry("jira/jira.xml", desk("Jira"))
			.bytes();

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(),
				zipFile("invokers.zip", ZipFiles.withEncryptedEntry(zip, "jira/jira.xml")));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "zip-unreadable");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	/** The content of the part with the ZIP file name is a valid invoker file, so a kept invoker would show. */
	@Test
	void uploadGivesZipUnreadableAndKeepsNothingWhenThePartWithAZipFileNameIsNotAZipFile() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(),
				zipFile("invokers.zip", desk("Desk").getBytes(StandardCharsets.UTF_8)));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "zip-unreadable");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	private void changeTheLimitTo1Mb(String admin) {
		MvcTestResult change = SettingsRequests.change(mvc, admin, SettingsRequests.changeBody(MAX_SIZE, "1"));
		assertThat(change).as("the change of the limit to 1 MB").hasStatusOk();
	}

	/** Removes the value of the limit from the database, so that the default applies to the other tests again. */
	private void resetTheLimit(String admin) {
		MvcTestResult reset = SettingsRequests.change(mvc, admin, SettingsRequests.changeBody(MAX_SIZE, "null"));
		assertThat(reset).as("the reset of the limit").hasStatusOk();
	}

	private long keptInvokersOf(LoggedInUser user) {
		return mongo.getCollection(COLLECTION).countDocuments(new Document("owner", user.userId()));
	}

	/**
	 * Runs the action with the log of the web layer at the level TRACE and the logs of the data access of Spring and of
	 * core at the level DEBUG, as an operator can set them, and sets the levels of before again after the action.
	 */
	private static <T> T withTheLogsAtTraceAndDebug(Supplier<T> action) {
		Map<String, LogLevel> levels = new LinkedHashMap<>();
		levels.put(WEB_LOGGER, LogLevel.TRACE);
		DEBUG_LOGGERS.forEach(logger -> levels.put(logger, LogLevel.DEBUG));
		LoggingSystem logging = LoggingSystem.get(InvokerUploadIntegrationTest.class.getClassLoader());
		Map<String, LogLevel> configured = new LinkedHashMap<>();
		levels.keySet().forEach(logger -> configured.put(logger,
				logging.getLoggerConfiguration(logger).getConfiguredLevel()));
		try {
			levels.forEach(logging::setLogLevel);
			levels.forEach((logger, level) -> assertThat(logging.getLoggerConfiguration(logger).getEffectiveLevel())
				.as("the level of the log %s", logger).isEqualTo(level));
			return action.get();
		}
		finally {
			configured.forEach(logging::setLogLevel);
		}
	}

	/** An XML file of an upload in the part {@value InvokerRequests#FILE_PART}, with the file name and the bytes. */
	private static MockPart xmlFile(String fileName, byte[] content) {
		return new MockPart(InvokerRequests.FILE_PART, fileName, content, MediaType.APPLICATION_XML);
	}

	/** A ZIP file of an upload in the part {@value InvokerRequests#FILE_PART}, with the file name and the bytes. */
	private static MockPart zipFile(String fileName, byte[] zip) {
		return new MockPart(InvokerRequests.FILE_PART, fileName, zip, ZIP);
	}

	/**
	 * The example file with the invoker name {@code Example Desk <suffix>}: each invoker of 1 owner has its own invoker
	 * name.
	 */
	private static String desk(String suffix) {
		return InvokerFiles.example().replace("<name>Example Desk</name>", "<name>Example Desk " + suffix + "</name>");
	}

	private static void assertKeyForm(String key) {
		assertThat(key).as("the invoker key").matches(KEY_FORM);
		assertThat(Base64.getUrlDecoder().decode(key)).as("the bytes of the invoker key").hasSize(KEY_BYTES);
	}

}
