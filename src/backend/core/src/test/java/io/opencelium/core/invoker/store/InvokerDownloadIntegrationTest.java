package io.opencelium.core.invoker.store;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockPart;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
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
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The owner of an invoker downloads it with {@code POST /api/invokers/download} and the body
 * {@code {"keys": ["<key>"]}}. The response is the file {@code <name>.xml}, with the invoker name, and the file has
 * equal content with the uploaded file, by the rules of equal content, for each example file and for a file of each
 * part of the scope list of equal content. When core added a number to the invoker name at the upload, the download
 * differs from the file only in that name. The upload of the downloaded file with {@code replace=true} replaces the
 * invoker, and the read gives the same JSON form as before.
 * <p>
 * An invoker key that no invoker has gives the status code 404 and the error {@code invoker-not-found}, and the field
 * {@code keys} of the response names the invoker key. The invoker of another owner gives the same response as an
 * invoker key that no invoker has. A body that is not {@code {"keys": [...]}} with 1 to {@value #MAX_KEYS} invoker
 * keys or {@code {"all": true}} gives the status code 400 and the error {@code invalid-download-request}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerDownloadIntegrationTest {

	private static final String COLLECTION = "invokers";

	private static final String DESK = "Example Desk";

	private static final String XML_EXTENSION = ".xml";

	/** The largest number of invoker keys of 1 download. */
	private static final int MAX_KEYS = 100;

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
		return Stream.of(arguments("an empty object", "{}"), arguments("no invoker key", "{\"keys\": []}"),
				arguments("the field key in place of keys", "{\"key\": \"" + unknownKey() + "\"}"),
				arguments((MAX_KEYS + 1) + " invoker keys", tooManyKeys));
	}

	/** The XML files of an upload, each with its own file name, in the order of the texts. */
	private static MockPart[] parts(List<String> files) {
		MockPart[] parts = new MockPart[files.size()];
		for (int i = 0; i < files.size(); i++) {
			parts[i] = InvokerRequests.xmlFile("invoker-" + (i + 1) + XML_EXTENSION, files.get(i));
		}
		return parts;
	}

	/** The file name of the header {@code Content-Disposition} of a download. */
	private static String fileNameOf(MvcTestResult download) {
		String header = download.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION);
		assertThat(header).as("the header %s", HttpHeaders.CONTENT_DISPOSITION).isNotNull();
		return ContentDisposition.parse(header).getFilename();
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
