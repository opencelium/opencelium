package io.opencelium.core.invoker.store;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockPart;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.assertion.InvokerFileAssertions;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The owner of invokers downloads them with {@code POST /api/invokers/download} and the body {@code {"keys": [...]}}
 * with 1 to {@value #MAX_KEYS} invoker keys, or the body {@code {"all": true}} for each invoker of the owner. 1 invoker
 * gives the file {@code <name>.xml}, with the invoker name, and the file has equal content with the uploaded file, by
 * the rules of equal content, for each example file and for a file of each part of the invoker format that the rules
 * of equal content name. 2 or more invokers give the ZIP file {@code invokers.zip} with the media type
 * {@code application/zip}: it has 1 entry {@code <name>.xml} for each invoker and no folder, and each entry has equal
 * content with its uploaded file. The entries have the order of the invoker keys of the body, and an invoker key that
 * the body names 2 times gives 1 file at the place of its first key, so 1 invoker key 2 times gives the file
 * {@code <name>.xml}. In each file name, each character of <code>\ / : * ? " &lt; &gt; |</code> and a {@code .} at the
 * start become {@code _}, and a later entry with the file name of an earlier entry, not case-sensitive, gets {@code -}
 * and the lowest available number. The body {@code {"all": true}} gives each invoker of the owner and no invoker of
 * another owner, in the order of the list {@code GET /api/invokers}: by invoker name, not case-sensitive. It gives the
 * file {@code <name>.xml} when the owner has 1 invoker. When core added a number to the invoker name at the upload, the
 * download differs from the file only in that name. The upload of the downloaded file with {@code replace=true}
 * replaces the invoker, and the read gives the same JSON form as before. No log line holds a text of a file at the
 * download of 1 file and of a ZIP file, as a text or as the numbers of its bytes, also with the log of the web layer at
 * the level TRACE and the log of the data access of Spring and of core at the level DEBUG, as an operator can set them.
 * <p>
 * An invoker key that no invoker has gives the status code 404 and the error {@code invoker-not-found}, also among
 * the keys of other invokers, and the response has no file: the field {@code keys} of the response names each unknown
 * invoker key once, in the order of the body, also for {@value #MAX_KEYS} unknown keys. The invoker of another owner
 * gives the same response as an invoker key that no invoker has. The body {@code {"all": true}} gives the status code
 * 404 and the error {@code no-invokers} when the owner has no invoker, also when another owner has invokers. A stored
 * invoker that core cannot read gives the status code 500 and the error {@code download-failed} when it is the only
 * invoker or the first invoker of a ZIP file, because the failure comes before the first byte: the response has no
 * file and no header {@code Content-Disposition}. The log line of the failure names only the class of the exception,
 * and no value of the stored invoker, also with the logs at the levels TRACE and DEBUG. A body
 * that is not {@code {"keys": [...]}} with 1 to {@value #MAX_KEYS} invoker keys or {@code {"all": true}} gives the
 * status code 400 and the error {@code invalid-download-request}: also a body that is not JSON, an empty body, a body
 * with a field 2 times, a body with text after the JSON value, a key that is not a text, a field {@code all} with
 * another value than {@code true}, a body with the 2 fields, and a body with a field that core does not know next to
 * the field of 1 of the 2 forms. Core reads a body of up to
 * {@value DownloadRequest#MAX_BODY_BYTES} bytes, and a longer body is no download request.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerDownloadIntegrationTest {

	private static final String COLLECTION = "invokers";

	private static final String DESK = "Example Desk";

	private static final String XML_EXTENSION = ".xml";

	/** The file name of the download of 2 or more invokers. */
	private static final String ZIP_FILE_NAME = "invokers.zip";

	private static final MediaType ZIP = new MediaType("application", "zip");

	/** The element of an invoker file with the invoker name, a child of the root element. */
	private static final String NAME_ELEMENT = "name";

	/** The largest number of invoker keys of 1 download. */
	private static final int MAX_KEYS = 100;

	/**
	 * The log of the web layer of Spring. At the level TRACE it writes the whole text form of each request body and
	 * each response body, and at DEBUG only its first 100 characters, so the test sets TRACE.
	 */
	private static final String WEB_LOGGER = "org.springframework.web";

	/**
	 * The loggers that an operator sets to DEBUG to follow a request: none of them may show a text of a file. The log
	 * of the MongoDB driver is not in the list, as in the log test of the upload.
	 */
	private static final List<String> DEBUG_LOGGERS = List.of("org.springframework.data.mongodb", "io.opencelium");

	/**
	 * A log line at the level ERROR that names a Java class of an exception with its package, for example
	 * {@code java.lang.IllegalStateException}.
	 */
	private static final Pattern ERROR_WITH_AN_EXCEPTION_CLASS = Pattern
		.compile("\\bERROR\\b.*\\b(?:[a-z_][a-z0-9_]*\\.)+[A-Z][A-Za-z0-9_$]*(?:Exception|Error)\\b");

	private static final SecureRandom RANDOM = new SecureRandom();

	/** Reads each number as a decimal, so that the test sees each digit and the scale of each number. */
	private static final JsonMapper EXACT = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerDownloadIntegrationTest.class, () -> dataDir);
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
	void downloadGivesTheFileWithTheInvokerNameAndTheExtensionXmlWhenTheOwnerDownloadsOneInvokerKey() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerRequests.keysOf(InvokerRequests.upload(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()))).get(0);

		MvcTestResult download = InvokerRequests.download(mvc, owner.sessionJwt(), key);

		assertThat(download).as("the download").hasStatusOk();
		assertThat(fileNameOf(download)).as("the file name").isEqualTo(DESK + XML_EXTENSION);
		InvokerFileAssertions.assertEqualContent("the download", bytes(InvokerFiles.example()), contentOf(download));
	}

	@Test
	void downloadGivesAFileWithEqualContentWhenTheOwnerDownloadsTheInvokerOfAValidFileOfEachPart() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> descriptions = new ArrayList<>(InvokerFiles.equalContentFiles().keySet());
		List<String> files = new ArrayList<>(InvokerFiles.equalContentFiles().values());
		MvcTestResult upload = InvokerRequests.upload(mvc, owner.sessionJwt(), parts(files));
		List<String> keys = InvokerRequests.keysOf(upload);
		List<String> names = JsonPath.read(LoginRequests.bodyOf(upload), "$[*].name");
		assertThat(keys).as("the invoker keys of the files").hasSameSizeAs(files);

		for (int i = 0; i < keys.size(); i++) {
			MvcTestResult download = InvokerRequests.download(mvc, owner.sessionJwt(), keys.get(i));

			assertThat(download).as("the download of %s", descriptions.get(i)).hasStatusOk();
			assertThat(fileNameOf(download)).as("the file name of %s", descriptions.get(i))
				.isEqualTo(names.get(i) + XML_EXTENSION);
			InvokerFileAssertions.assertEqualContent("the download of " + descriptions.get(i), bytes(files.get(i)),
					contentOf(download));
		}
	}

	@Test
	void downloadDiffersFromTheFileOnlyInTheInvokerNameWhenTheInvokerNameHasANumberFromTheUpload() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		InvokerRequests.keysOf(InvokerRequests.upload(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example())));
		MvcTestResult second = InvokerRequests.upload(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk-copy.xml", InvokerFiles.example()));
		String key = InvokerRequests.keysOf(second).get(0);
		assertThat(JsonPath.<String>read(LoginRequests.bodyOf(second), "$[0].name")).as("the name with the number")
			.isEqualTo(DESK + "_2");

		MvcTestResult download = InvokerRequests.download(mvc, owner.sessionJwt(), key);

		assertThat(download).as("the download").hasStatusOk();
		assertThat(fileNameOf(download)).as("the file name").isEqualTo(DESK + "_2" + XML_EXTENSION);
		String withTheNumber = InvokerFiles.example()
			.replace("<name>" + DESK + "</name>", "<name>" + DESK + "_2</name>");
		InvokerFileAssertions.assertEqualContent("the download of the name with the number", bytes(withTheNumber),
				contentOf(download));
	}

	@Test
	void uploadWithReplaceGivesTheSameJsonFormWhenTheOwnerUploadsTheDownloadedFiles() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> files = new ArrayList<>(InvokerFiles.equalContentFiles().values());
		List<String> keys = InvokerRequests.keysOf(InvokerRequests.upload(mvc, owner.sessionJwt(), parts(files)));
		assertThat(keys).as("the invoker keys of the files").hasSameSizeAs(files);
		List<String> before = new ArrayList<>();
		List<MockPart> downloaded = new ArrayList<>();
		for (String key : keys) {
			MvcTestResult read = InvokerRequests.read(mvc, owner.sessionJwt(), key);
			assertThat(read).as("the read before the replace").hasStatusOk();
			before.add(LoginRequests.bodyOf(read));
			MvcTestResult download = InvokerRequests.download(mvc, owner.sessionJwt(), key);
			assertThat(download).as("the download").hasStatusOk();
			downloaded.add(InvokerRequests.xmlFile(fileNameOf(download), contentOf(download)));
		}

		MvcTestResult replace = InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				downloaded.toArray(MockPart[]::new));

		assertThat(InvokerRequests.keysOf(replace)).as("the invoker keys of the replace").isEqualTo(keys);
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(replace), "$[*].result"))
			.as("the results of the replace").hasSameSizeAs(keys).containsOnly("replaced");
		for (int i = 0; i < keys.size(); i++) {
			MvcTestResult read = InvokerRequests.read(mvc, owner.sessionJwt(), keys.get(i));
			assertThat(read).as("the read after the replace").hasStatusOk();
			assertThat(EXACT.readTree(LoginRequests.bodyOf(read)))
				.as("the JSON form of the invoker %d after the replace", i + 1)
				.isEqualTo(EXACT.readTree(before.get(i)));
		}
	}

	/**
	 * The body names the invokers in an order that is neither the order of the upload nor the order of the invoker
	 * names, so the order of the entries comes from the body.
	 */
	@Test
	void downloadGivesInvokersZipWithAnXmlFileForEachInvokerInTheOrderOfTheBodyWhenTheOwnerDownloadsThreeKeys() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		Map<String, String> files = new LinkedHashMap<>();
		files.put(DESK, InvokerFiles.example());
		files.put("Äpfel Token Desk", withInvokerName(InvokerFiles.authenticationExample(), "Äpfel Token Desk"));
		files.put("Example Issue Tracker", InvokerFiles.paginationExample());
		List<String> keys = upload(owner, files);

		MvcTestResult download = InvokerRequests.download(mvc, owner.sessionJwt(), keys.get(2), keys.get(0),
				keys.get(1));

		Map<String, byte[]> entries = zipEntriesOf(download);
		assertThat(invokerNamesOf(entries)).as("the invoker name in each entry, in the order of the entries")
			.containsExactly(entry("Example Issue Tracker.xml", "Example Issue Tracker"),
					entry(DESK + XML_EXTENSION, DESK), entry("Äpfel Token Desk.xml", "Äpfel Token Desk"));
		assertEachEntryHasEqualContent(entries, files);
	}

	/**
	 * The body names the second invoker of the upload first, so its file is first in the ZIP file, and the second key
	 * of that invoker gives no second file.
	 */
	@Test
	void downloadGivesOneFileForEachInvokerAtThePlaceOfItsFirstKeyWhenTheBodyNamesAnInvokerKeyTwoTimes() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		Map<String, String> files = new LinkedHashMap<>();
		files.put(DESK, InvokerFiles.example());
		files.put("Example Issue Tracker", InvokerFiles.paginationExample());
		List<String> keys = upload(owner, files);

		MvcTestResult download = InvokerRequests.download(mvc, owner.sessionJwt(), keys.get(1), keys.get(0),
				keys.get(1));

		Map<String, byte[]> entries = zipEntriesOf(download);
		assertThat(invokerNamesOf(entries)).as("the invoker name in each entry, in the order of the entries")
			.containsExactly(entry("Example Issue Tracker.xml", "Example Issue Tracker"),
					entry(DESK + XML_EXTENSION, DESK));
		assertEachEntryHasEqualContent(entries, files);
	}

	/** 1 invoker key 2 times is 1 invoker, and 1 invoker gives its XML file, not a ZIP file. */
	@Test
	void downloadGivesTheXmlFileWhenTheBodyNamesOneInvokerKeyTwoTimes() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = upload(owner, Map.of(DESK, InvokerFiles.example())).get(0);

		MvcTestResult download = InvokerRequests.download(mvc, owner.sessionJwt(), key, key);

		assertXmlFile(download, DESK + XML_EXTENSION, InvokerFiles.example());
	}

	@Test
	void downloadGivesAnUnderscoreForEachCharacterThatAFileNameCannotHaveWhenTheOwnerDownloadsOneInvoker() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String name = ".Desk a/b:c";
		String file = withInvokerName(InvokerFiles.example(), name);
		String key = upload(owner, Map.of(name, file)).get(0);

		MvcTestResult download = InvokerRequests.download(mvc, owner.sessionJwt(), key);

		assertXmlFile(download, "_Desk a_b_c.xml", file);
	}

	/**
	 * The invoker names {@code a/b}, {@code a:b} and {@code A?B} give 1 file name, not case-sensitive. The body names
	 * the invokers in another order than the upload and the invoker names, and the entries and their numbers follow the
	 * order of the body.
	 */
	@Test
	void downloadNumbersALaterEntryWithTheFileNameOfAnEarlierEntryInTheOrderOfTheBodyWhenInvokerNamesGiveOneFileName() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		Map<String, String> files = new LinkedHashMap<>();
		files.put("a/b", withInvokerName(InvokerFiles.example(), "a/b"));
		files.put("a:b", withInvokerName(InvokerFiles.authenticationExample(), "a:b"));
		files.put("A?B", withInvokerName(InvokerFiles.paginationExample(), "A?B"));
		List<String> keys = upload(owner, files);

		MvcTestResult download = InvokerRequests.download(mvc, owner.sessionJwt(), keys.get(1), keys.get(0),
				keys.get(2));

		Map<String, byte[]> entries = zipEntriesOf(download);
		assertThat(invokerNamesOf(entries)).as("the invoker name in each entry, in the order of the entries")
			.containsExactly(entry("a_b.xml", "a:b"), entry("a_b-2.xml", "a/b"), entry("A_B-3.xml", "A?B"));
		assertEachEntryHasEqualContent(entries, files);
	}

	/**
	 * The other owner has an invoker with an invoker name of the owner, and an invoker with its own invoker name. The
	 * list orders the invokers by invoker name, not case-sensitive: {@code a/b} comes before {@code a:b}, and both come
	 * before {@code Example Desk}, which an order with the case puts first. The upload has another order.
	 */
	@Test
	void downloadGivesEachInvokerOfTheOwnerInTheOrderOfTheListAndNoInvokerOfAnotherOwnerWhenTheBodyIsAllTrue() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		Map<String, String> files = new LinkedHashMap<>();
		files.put(DESK, InvokerFiles.example());
		files.put("a/b", withInvokerName(InvokerFiles.authenticationExample(), "a/b"));
		files.put("a:b", withInvokerName(InvokerFiles.paginationExample(), "a:b"));
		upload(owner, files);
		Map<String, String> filesOfTheOther = new LinkedHashMap<>();
		filesOfTheOther.put(DESK, InvokerFiles.example());
		filesOfTheOther.put("Other Desk", withInvokerName(InvokerFiles.escapedCharacters(), "Other Desk"));
		upload(other, filesOfTheOther);

		MvcTestResult download = InvokerRequests.downloadAll(mvc, owner.sessionJwt());

		Map<String, byte[]> entries = zipEntriesOf(download);
		assertThat(invokerNamesOf(entries)).as("the invoker name in each entry, in the order of the entries")
			.containsExactly(entry("a_b.xml", "a/b"), entry("a_b-2.xml", "a:b"), entry(DESK + XML_EXTENSION, DESK));
		assertEachEntryHasEqualContent(entries, files);
	}

	@Test
	void downloadGivesTheXmlFileWhenTheBodyIsAllTrueAndTheOwnerHasOneInvoker() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		upload(owner, Map.of(DESK, InvokerFiles.example()));
		upload(other, Map.of("Example Issue Tracker", InvokerFiles.paginationExample()));

		MvcTestResult download = InvokerRequests.downloadAll(mvc, owner.sessionJwt());

		assertXmlFile(download, DESK + XML_EXTENSION, InvokerFiles.example());
	}

	@Test
	void downloadGivesTheErrorNoInvokersWhenTheBodyIsAllTrueAndTheOwnerHasNoInvokerButAnotherOwnerHasOne() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		upload(other, Map.of(DESK, InvokerFiles.example()));

		MvcTestResult download = InvokerRequests.downloadAll(mvc, user.sessionJwt());

		LoginRequests.assertProblem(download, HttpStatus.NOT_FOUND, "no-invokers");
	}

	@Test
	void downloadGivesInvokerNotFoundThatNamesTheKeyWhenNoInvokerHasTheKey() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = unknownKey();

		MvcTestResult download = InvokerRequests.download(mvc, user.sessionJwt(), key);

		LoginRequests.assertProblem(download, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(download), "$.keys")).as("the unknown keys")
			.containsExactly(key);
	}

	/**
	 * The test compares the download of the invoker of another owner with a download of the same invoker key after the
	 * invoker is gone, so that the 2 responses can be equal in each byte.
	 */
	@Test
	void downloadGivesTheResponseOfAnUnknownKeyWhenTheInvokerBelongsToAnotherOwner() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerRequests.keysOf(InvokerRequests.upload(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()))).get(0);
		assertThat(InvokerRequests.download(mvc, owner.sessionJwt(), key)).as("the download of the owner")
			.hasStatusOk();

		MvcTestResult downloadOfAnother = InvokerRequests.download(mvc, other.sessionJwt(), key);

		long removed = mongo.getCollection(COLLECTION).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed invoker").isEqualTo(1L);
		MvcTestResult downloadOfUnknown = InvokerRequests.download(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(downloadOfUnknown, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(downloadOfAnother).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(downloadOfAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(downloadOfUnknown.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(downloadOfAnother)).as("the body")
			.isEqualTo(LoginRequests.bodyOf(downloadOfUnknown));
	}

	/** Core finds each invoker key before the first byte of a file, so an unknown key gives no part of a ZIP file. */
	@Test
	void downloadGivesInvokerNotFoundThatNamesEachUnknownKeyOnceInTheOrderOfTheBodyWhenSomeOfTheKeysAreUnknown() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = upload(owner, Map.of(DESK, InvokerFiles.example())).get(0);
		String firstUnknown = unknownKey();
		String secondUnknown = unknownKey();

		MvcTestResult download = InvokerRequests.download(mvc, owner.sessionJwt(), firstUnknown, key, secondUnknown,
				firstUnknown);

		LoginRequests.assertProblem(download, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(download), "$.keys")).as("the unknown keys")
			.containsExactly(firstUnknown, secondUnknown);
	}

	/**
	 * The test compares the download with the key of the invoker of another owner with a download of the same keys
	 * after that invoker is gone, so that the 2 responses can be equal in each byte.
	 */
	@Test
	void downloadGivesTheResponseOfAnUnknownKeyWhenOneOfTheKeysBelongsToTheInvokerOfAnotherOwner() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String keyOfTheOwner = upload(owner, Map.of(DESK, InvokerFiles.example())).get(0);
		String keyOfTheOther = upload(other, Map.of("Example Issue Tracker", InvokerFiles.paginationExample())).get(0);
		assertThat(InvokerRequests.download(mvc, other.sessionJwt(), keyOfTheOther)).as("the download of the other")
			.hasStatusOk();

		MvcTestResult downloadWithAnother = InvokerRequests.download(mvc, other.sessionJwt(), keyOfTheOther,
				keyOfTheOwner);

		long removed = mongo.getCollection(COLLECTION)
			.deleteOne(new Document("_id", keyOfTheOwner))
			.getDeletedCount();
		assertThat(removed).as("the removed invoker").isEqualTo(1L);
		MvcTestResult downloadWithUnknown = InvokerRequests.download(mvc, other.sessionJwt(), keyOfTheOther,
				keyOfTheOwner);
		LoginRequests.assertProblem(downloadWithUnknown, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(downloadWithUnknown), "$.keys"))
			.as("the unknown keys").containsExactly(keyOfTheOwner);
		assertThat(downloadWithAnother).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(downloadWithAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(downloadWithUnknown.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(downloadWithAnother)).as("the body")
			.isEqualTo(LoginRequests.bodyOf(downloadWithUnknown));
	}

	/** The largest number of invoker keys is a download request, so core looks for the invoker of each key. */
	@Test
	void downloadGivesInvokerNotFoundThatNamesEachKeyWhenTheBodyHas100UnknownKeys() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = Stream.generate(InvokerDownloadIntegrationTest::unknownKey).limit(MAX_KEYS).toList();

		MvcTestResult download = InvokerRequests.download(mvc, user.sessionJwt(), keys.toArray(String[]::new));

		LoginRequests.assertProblem(download, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(download), "$.keys")).as("the unknown keys")
			.containsExactlyElementsOf(keys);
	}

	/**
	 * The first invoker of the body cannot be read, so the download fails before the first byte of the ZIP file: the
	 * response is the error and no part of a file.
	 */
	@Test
	void downloadGivesTheErrorDownloadFailedAndNoFileWhenCoreCannotReadTheFirstInvokerOfTheKeys() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = upload(owner, deskAndIssueTracker());
		damage(keys.get(0), InvokerFiles.marker());

		MvcTestResult download = InvokerRequests.download(mvc, owner.sessionJwt(), keys.get(0), keys.get(1));

		assertDownloadFailed("the download of the 2 keys", download);
	}

	@Test
	void downloadGivesTheErrorDownloadFailedAndNoFileWhenCoreCannotReadTheInvokerOfTheOnlyKey() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = upload(owner, Map.of(DESK, InvokerFiles.example())).get(0);
		damage(key, InvokerFiles.marker());

		MvcTestResult download = InvokerRequests.download(mvc, owner.sessionJwt(), key);

		assertDownloadFailed("the download of the key", download);
	}

	/**
	 * The download of all invokers reads only the invoker keys and the invoker names before the ZIP file. The first
	 * invoker of the list, {@value #DESK}, cannot be read, so the download fails before the first byte of the ZIP file.
	 */
	@Test
	void downloadGivesTheErrorDownloadFailedWhenTheBodyIsAllTrueAndCoreCannotReadTheFirstInvokerOfTheList() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> keys = upload(owner, deskAndIssueTracker());
		damage(keys.get(0), InvokerFiles.marker());

		MvcTestResult download = InvokerRequests.downloadAll(mvc, owner.sessionJwt());

		assertDownloadFailed("the download of all invokers", download);
	}

	/**
	 * The damaged invoker holds the marker in place of its parts. The test looks for the marker as in the other log
	 * tests, and for the line of each failure: a line at the level ERROR that names the class of an exception.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void downloadWritesOnlyTheClassOfTheExceptionToTheLogWhenCoreCannotReadAStoredInvoker(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String marker = InvokerFiles.marker();
		List<String> keys = upload(owner, deskAndIssueTracker());
		damage(keys.get(0), marker);

		int startOfTheFirst = output.getAll().length();
		MvcTestResult downloadOfOneKey = withTheLogsAtTraceAndDebug(
				() -> InvokerRequests.download(mvc, owner.sessionJwt(), keys.get(0)));
		int startOfTheSecond = output.getAll().length();
		MvcTestResult downloadOfTwoKeys = withTheLogsAtTraceAndDebug(
				() -> InvokerRequests.download(mvc, owner.sessionJwt(), keys.get(0), keys.get(1)));

		assertDownloadFailed("the download of 1 key", downloadOfOneKey);
		assertDownloadFailed("the download of 2 keys", downloadOfTwoKeys);
		String log = output.getAll();
		assertThat(log.substring(startOfTheFirst, startOfTheSecond)).as("the log of the download of 1 key")
			.containsPattern(ERROR_WITH_AN_EXCEPTION_CLASS);
		assertThat(log.substring(startOfTheSecond)).as("the log of the download of 2 keys")
			.containsPattern(ERROR_WITH_AN_EXCEPTION_CLASS);
		byte[] markerBytes = bytes(marker);
		assertThat(log).as("the log")
			.doesNotContain(marker)
			.doesNotContainIgnoringCase(HexFormat.of().formatHex(markerBytes))
			.doesNotContain(decimalNumbers(markerBytes));
	}

	/**
	 * The keys of the body need not belong to an invoker: core refuses the form of the body before it looks for an
	 * invoker.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidBodies")
	void downloadGivesInvalidDownloadRequestWhenTheBodyIsNotOneOfTheTwoFormsOfADownload(String description,
			String body) {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult download = InvokerRequests.downloadWithBody(mvc, user.sessionJwt(), body);

		LoginRequests.assertProblem(download, HttpStatus.BAD_REQUEST, "invalid-download-request");
	}

	static Stream<Arguments> invalidBodies() {
		String tooManyKeys = Stream.generate(InvokerDownloadIntegrationTest::unknownKey)
			.limit(MAX_KEYS + 1)
			.map(key -> "\"" + key + "\"")
			.collect(Collectors.joining(", ", "{\"keys\": [", "]}"));
		String oneKey = "{\"keys\": [\"" + unknownKey() + "\"]}";
		return Stream.of(arguments("an empty object", "{}"), arguments("no invoker key", "{\"keys\": []}"),
				arguments("the field key in place of keys", "{\"key\": \"" + unknownKey() + "\"}"),
				arguments((MAX_KEYS + 1) + " invoker keys", tooManyKeys),
				arguments("a text that is not JSON", "keys=" + unknownKey()), arguments("an empty body", ""),
				arguments("the field keys 2 times",
						"{\"keys\": [\"" + unknownKey() + "\"], \"keys\": [\"" + unknownKey() + "\"]}"),
				arguments("a second JSON value after the body", oneKey + " {}"),
				arguments("a key that is a number", "{\"keys\": [42]}"),
				arguments("a second key that is a number", "{\"keys\": [\"" + unknownKey() + "\", 42]}"),
				arguments("the field keys with null", "{\"keys\": null}"),
				arguments("the field all with false", "{\"all\": false}"),
				arguments("the field all with the text true", "{\"all\": \"true\"}"),
				arguments("the field all with null", "{\"all\": null}"),
				arguments("the field all with the number 1", "{\"all\": 1}"),
				arguments("the field all 2 times", "{\"all\": true, \"all\": true}"),
				arguments("the fields all and keys", "{\"all\": true, \"keys\": [\"" + unknownKey() + "\"]}"),
				arguments("the field all and an unknown field", "{\"all\": true, \"extra\": 1}"),
				arguments("the field keys and an unknown field",
						"{\"keys\": [\"" + unknownKey() + "\"], \"extra\": 1}"));
	}

	/** The body has the largest size that core reads, so core reads it and looks for the invoker of its key. */
	@Test
	void downloadGivesInvokerNotFoundWhenTheBodyOfAnUnknownKeyHasTheLargestSizeThatCoreReads() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = unknownKey();

		MvcTestResult download = InvokerRequests.downloadWithBody(mvc, user.sessionJwt(),
				bodyOfSize(key, DownloadRequest.MAX_BODY_BYTES));

		LoginRequests.assertProblem(download, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(download), "$.keys")).as("the unknown keys")
			.containsExactly(key);
	}

	@Test
	void downloadGivesInvalidDownloadRequestWhenTheBodyOfAKeyIsOneByteLargerThanTheLargestSizeThatCoreReads() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult download = InvokerRequests.downloadWithBody(mvc, user.sessionJwt(),
				bodyOfSize(unknownKey(), DownloadRequest.MAX_BODY_BYTES + 1));

		LoginRequests.assertProblem(download, HttpStatus.BAD_REQUEST, "invalid-download-request");
	}

	/**
	 * The marker is in each part of the file that can hold a free text. Spring writes the text form of a body of bytes
	 * as the numbers of its bytes: as hexadecimal digits without a separator, or as decimal numbers with a comma and a
	 * space between them. So the test looks for the marker as a text and as its UTF-8 bytes in the 2 forms.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void downloadWritesNoTextOfTheFileToTheLogWhenTheWebLogIsAtTraceAndTheDataAccessAndCoreLogsAreAtDebug(
			CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String marker = InvokerFiles.marker();

		MvcTestResult download = withTheLogsAtTraceAndDebug(() -> {
			List<String> keys = InvokerRequests.keysOf(InvokerRequests.upload(mvc, owner.sessionJwt(),
					InvokerRequests.xmlFile("every-part.xml", InvokerFiles.eachPart(marker))));
			assertThat(keys).as("the invoker keys").hasSize(1);
			return InvokerRequests.download(mvc, owner.sessionJwt(), keys.get(0));
		});

		assertThat(download).as("the download of the owner").hasStatusOk();
		assertThat(new String(contentOf(download), StandardCharsets.UTF_8)).as("the downloaded file").contains(marker);
		byte[] markerBytes = bytes(marker);
		assertThat(output.getAll()).as("the log")
			.doesNotContain(marker)
			.doesNotContainIgnoringCase(HexFormat.of().formatHex(markerBytes))
			.doesNotContain(decimalNumbers(markerBytes));
	}

	/**
	 * The 2 invokers come from 1 file with the marker in each part that can hold a free text, and the second gets a
	 * number in its invoker name at the upload. A ZIP file keeps the file name of each entry without compression, and
	 * the file name holds the invoker name with the marker, so the bytes of the ZIP file hold the marker as a text.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void downloadWritesNoTextOfTheFilesToTheLogWhenTheOwnerDownloadsAZipFileAndTheLogsAreAtTraceAndDebug(
			CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String marker = InvokerFiles.marker();

		MvcTestResult download = withTheLogsAtTraceAndDebug(() -> {
			List<String> keys = InvokerRequests.keysOf(InvokerRequests.upload(mvc, owner.sessionJwt(),
					InvokerRequests.xmlFile("every-part.xml", InvokerFiles.eachPart(marker)),
					InvokerRequests.xmlFile("every-part-copy.xml", InvokerFiles.eachPart(marker))));
			assertThat(keys).as("the invoker keys").hasSize(2);
			return InvokerRequests.download(mvc, owner.sessionJwt(), keys.toArray(String[]::new));
		});

		Map<String, byte[]> entries = zipEntriesOf(download);
		assertThat(entries).as("the entries of the ZIP file").hasSize(2);
		entries.forEach((entryName, content) -> {
			assertThat(entryName).as("the file name of an entry").contains(marker);
			assertThat(new String(content, StandardCharsets.UTF_8)).as("the entry %s", entryName).contains(marker);
		});
		assertThat(new String(contentOf(download), StandardCharsets.UTF_8)).as("the ZIP file").contains(marker);
		byte[] markerBytes = bytes(marker);
		assertThat(output.getAll()).as("the log")
			.doesNotContain(marker)
			.doesNotContainIgnoringCase(HexFormat.of().formatHex(markerBytes))
			.doesNotContain(decimalNumbers(markerBytes));
	}

	/**
	 * A body {@code {"keys": ["<key>"]}} with spaces before its last character, so that it has exactly the number of
	 * bytes. The key is ASCII, so 1 character is 1 byte.
	 */
	private static String bodyOfSize(String key, int bytes) {
		String start = "{\"keys\": [\"" + key + "\"]";
		String end = "}";
		return start + " ".repeat(bytes - start.length() - end.length()) + end;
	}

	/** The bytes as decimal numbers with a comma and a space between them, as the text form of a list writes them. */
	private static String decimalNumbers(byte[] bytes) {
		StringBuilder numbers = new StringBuilder();
		for (int i = 0; i < bytes.length; i++) {
			numbers.append(i == 0 ? "" : ", ").append(bytes[i]);
		}
		return numbers.toString();
	}

	/**
	 * Runs the action with the log of the web layer at the level TRACE and the logs of the data access of Spring and of
	 * core at the level DEBUG, as an operator can set them, and sets the levels of before again after the action.
	 */
	private static <T> T withTheLogsAtTraceAndDebug(Supplier<T> action) {
		Map<String, LogLevel> levels = new LinkedHashMap<>();
		levels.put(WEB_LOGGER, LogLevel.TRACE);
		DEBUG_LOGGERS.forEach(logger -> levels.put(logger, LogLevel.DEBUG));
		LoggingSystem logging = LoggingSystem.get(InvokerDownloadIntegrationTest.class.getClassLoader());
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

	/** The XML files of an upload, each with its own file name, in the order of the texts. */
	private static MockPart[] parts(List<String> files) {
		MockPart[] parts = new MockPart[files.size()];
		for (int i = 0; i < files.size(); i++) {
			parts[i] = InvokerRequests.xmlFile("invoker-" + (i + 1) + XML_EXTENSION, files.get(i));
		}
		return parts;
	}

	/**
	 * Uploads the files for the owner in their order and gives the invoker keys in the same order. Each invoker gets
	 * the invoker name of its file without a number, so the owner has no invoker with 1 of the names before.
	 *
	 * @param files the files by their invoker names
	 */
	private List<String> upload(LoggedInUser owner, Map<String, String> files) {
		MvcTestResult upload = InvokerRequests.upload(mvc, owner.sessionJwt(), parts(new ArrayList<>(files.values())));
		List<String> keys = InvokerRequests.keysOf(upload);
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(upload), "$[*].name"))
			.as("the invoker names of the upload").containsExactlyElementsOf(files.keySet());
		return keys;
	}

	/** The example file and the example file of the paging, by their invoker names, in the order of their names. */
	private static Map<String, String> deskAndIssueTracker() {
		Map<String, String> files = new LinkedHashMap<>();
		files.put(DESK, InvokerFiles.example());
		files.put("Example Issue Tracker", InvokerFiles.paginationExample());
		return files;
	}

	/**
	 * Makes the stored invoker unreadable for core: the text takes the place of its parts. The invoker keeps its key,
	 * its tenant, its owner and its invoker name, so core still finds it by its key and in the list of its owner.
	 */
	private void damage(String key, String text) {
		long changed = mongo.getCollection(COLLECTION)
			.updateOne(new Document(InvokerDocument.ID, key),
					new Document("$set", new Document(InvokerDocument.INVOKER, text)))
			.getModifiedCount();
		assertThat(changed).as("the damaged invoker").isEqualTo(1L);
	}

	/** Asserts that the download is the error {@code download-failed}, with no file name and no part of a file. */
	private static void assertDownloadFailed(String description, MvcTestResult download) {
		assertThat(download).as(description).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
		LoginRequests.assertProblem(download, HttpStatus.INTERNAL_SERVER_ERROR, "download-failed");
		assertThat(download.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION))
			.as("the header %s of %s", HttpHeaders.CONTENT_DISPOSITION, description)
			.isNull();
	}

	/**
	 * Asserts that the download is the XML file with the file name as an attachment, and that the file has equal
	 * content with the uploaded file.
	 */
	private static void assertXmlFile(MvcTestResult download, String fileName, String uploaded) {
		assertThat(download).as("the download").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_XML);
		assertThat(dispositionOf(download).isAttachment()).as("the download as an attachment").isTrue();
		assertThat(fileNameOf(download)).as("the file name").isEqualTo(fileName);
		InvokerFileAssertions.assertEqualContent("the download", bytes(uploaded), contentOf(download));
	}

	/**
	 * Asserts that the download is the ZIP file {@value #ZIP_FILE_NAME} as an attachment, with the media type
	 * {@code application/zip}, and gives its entries by their file names, in the order of the ZIP file. No entry is a
	 * folder, and no 2 entries have 1 file name. The reader takes each file name as UTF-8.
	 */
	private static Map<String, byte[]> zipEntriesOf(MvcTestResult download) {
		assertThat(download).as("the download").hasStatusOk().hasContentTypeCompatibleWith(ZIP);
		assertThat(dispositionOf(download).isAttachment()).as("the download as an attachment").isTrue();
		assertThat(fileNameOf(download)).as("the file name").isEqualTo(ZIP_FILE_NAME);
		Map<String, byte[]> entries = new LinkedHashMap<>();
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(contentOf(download)),
				StandardCharsets.UTF_8)) {
			for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				assertThat(entry.isDirectory()).as("the entry %s as a folder", entry.getName()).isFalse();
				assertThat(entries).as("the entries before %s", entry.getName()).doesNotContainKey(entry.getName());
				entries.put(entry.getName(), zip.readAllBytes());
			}
		}
		catch (IOException unreadable) {
			throw new AssertionError("The download is no readable ZIP file.", unreadable);
		}
		return entries;
	}

	/** The invoker name in each entry, by the file name of the entry, in the order of the entries. */
	private static Map<String, String> invokerNamesOf(Map<String, byte[]> entries) {
		Map<String, String> names = new LinkedHashMap<>();
		entries.forEach((entryName, content) -> names.put(entryName, invokerNameOf(content)));
		return names;
	}

	/** The text of the element {@value #NAME_ELEMENT}, the child of the root element of the invoker file. */
	private static String invokerNameOf(byte[] file) {
		NodeList children = InvokerFileAssertions.document(file).getDocumentElement().getChildNodes();
		for (int i = 0; i < children.getLength(); i++) {
			if (children.item(i) instanceof Element element && NAME_ELEMENT.equals(element.getTagName())) {
				return element.getTextContent();
			}
		}
		throw new AssertionError("The invoker file has no element " + NAME_ELEMENT + ".");
	}

	/**
	 * Asserts that each entry has equal content with the uploaded file of the invoker name in the entry.
	 *
	 * @param files the uploaded files by their invoker names
	 */
	private static void assertEachEntryHasEqualContent(Map<String, byte[]> entries, Map<String, String> files) {
		entries.forEach((entryName, content) -> {
			String invokerName = invokerNameOf(content);
			assertThat(files).as("the uploaded files with the invoker name of the entry %s", entryName)
				.containsKey(invokerName);
			InvokerFileAssertions.assertEqualContent("the entry " + entryName, bytes(files.get(invokerName)),
					content);
		});
	}

	/**
	 * The file with the invoker name in place of its own. The first element {@value #NAME_ELEMENT} of each file of
	 * {@link InvokerFiles} is its invoker name.
	 *
	 * @param name an invoker name that needs no XML escape
	 */
	private static String withInvokerName(String file, String name) {
		return file.replaceFirst("<" + NAME_ELEMENT + ">[^<]*</" + NAME_ELEMENT + ">",
				Matcher.quoteReplacement("<" + NAME_ELEMENT + ">" + name + "</" + NAME_ELEMENT + ">"));
	}

	/** The file name of the header {@code Content-Disposition} of a download. */
	private static String fileNameOf(MvcTestResult download) {
		return dispositionOf(download).getFilename();
	}

	/** The header {@code Content-Disposition} of a download. */
	private static ContentDisposition dispositionOf(MvcTestResult download) {
		String header = download.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION);
		assertThat(header).as("the header %s", HttpHeaders.CONTENT_DISPOSITION).isNotNull();
		return ContentDisposition.parse(header);
	}

	private static byte[] contentOf(MvcTestResult download) {
		return download.getResponse().getContentAsByteArray();
	}

	private static byte[] bytes(String file) {
		return file.getBytes(StandardCharsets.UTF_8);
	}

	/** An invoker key of the form of core that no invoker has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
