package io.opencelium.core.invoker;

import java.net.InetSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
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

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.UserFixture;

import static io.opencelium.core.testsupport.SettingsRequests.field;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The limit of the size of an invoker file, {@code invokers.max-size-mb}, is a setting of the installation: a whole
 * number of MB from 1 to 12, with the default 10, where 1 MB is 1,048,576 bytes. The check endpoint applies the limit
 * of the database at each check, so a change through the settings API applies to the next check without a restart: a
 * file 1 byte larger than the limit gets the status code 413 and the error {@code invoker-too-large}. A session JWT is
 * sufficient for the check, also the session JWT of an OpenCelium user without a role; a request without a session
 * JWT gets the status code 401 and no body.
 * <p>
 * The check of a valid file gives its JSON form and no field {@code errors}. The check keeps nothing and sends no
 * request to the API of the invoker, and no log line holds a text of the file.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class InvokerCheckIntegrationTest {

	private static final String PATH = "/api/invokers/check";

	private static final String MAX_SIZE = "invokers.max-size-mb";

	private static final int MB = 1_048_576;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerCheckIntegrationTest.class, () -> dataDir);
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
	void removeTheSettingsOfAnotherTest() {
		mongo.getCollection("settings").deleteMany(new Document());
	}

	@Test
	void checkGivesInvokerTooLargeWhenTheFileIsOneByteAboveALimitThatTheSettingsApiChanged() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		byte[] file = InvokerFiles.exampleOfSize(MB + 1);
		assertThat(check(admin, file)).as("the check with the default limit").hasStatusOk();

		MvcTestResult change = SettingsRequests.change(mvc, admin, limitBody(1));
		assertThat(change).as("the change of the limit to 1 MB").hasStatusOk();

		LoginRequests.assertProblem(check(admin, file), HttpStatus.CONTENT_TOO_LARGE, "invoker-too-large");
	}

	@Test
	void checkGivesInvokerTooLargeWhenTheFileIsOneByteAboveTheDefaultLimitOf10Mb() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult check = check(admin, InvokerFiles.exampleOfSize(10 * MB + 1));

		LoginRequests.assertProblem(check, HttpStatus.CONTENT_TOO_LARGE, "invoker-too-large");
	}

	@Test
	void checkGivesValidWhenAnOpenCeliumUserWithoutARoleSendsASafeAndWellFormedFile() {
		String password = "Pw-" + UUID.randomUUID();
		UserFixture.aUser("bob", password).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, "bob", password);
		assertThat(login).as("the login of a user without a role").hasStatusOk();

		MvcTestResult check = check(LoginRequests.sessionJwtOf(login), InvokerFiles.example().getBytes(UTF_8));

		assertThat(check).hasStatusOk();
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(true);
	}

	/**
	 * Each part of the file that can hold a free text has the marker. The item {@code url} names a local port that
	 * accepts no connection itself: a connection of the check would wait in the queue of the port.
	 */
	@Test
	void checkGivesTheJsonFormAndKeepsNothingAndSendsNoRequestAndLogsNoTextOfTheFileWhenTheFileIsValid(
			CapturedOutput output) throws Exception {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String marker = InvokerFiles.marker();
		try (ServerSocketChannel desk = ServerSocketChannel.open()) {
			desk.bind(new InetSocketAddress("127.0.0.1", 0));
			desk.configureBlocking(false);
			String url = "http://127.0.0.1:" + ((InetSocketAddress) desk.getLocalAddress()).getPort();
			String file = InvokerFiles.eachPart(marker).replace(InvokerFiles.DESK_URL, url);
			String jsonForm = InvokerFiles.eachPartJsonForm(marker).replace(InvokerFiles.DESK_URL, url);
			Map<String, Long> before = documentsOfEachCollection();

			MvcTestResult check = check(admin, file.getBytes(UTF_8));

			assertThat(check).hasStatusOk();
			JSONAssert.assertEquals("{ \"valid\": true, \"invoker\": " + jsonForm + " }",
					check.getResponse().getContentAsString(UTF_8), JSONCompareMode.STRICT);
			assertThat(check).bodyJson().doesNotHavePath("$.errors");
			assertThat(output.getAll()).as("the log").doesNotContain(marker);
			assertThat(documentsOfEachCollection()).as("the documents of each collection").isEqualTo(before);
			try (SocketChannel connection = desk.accept()) {
				assertThat(connection).as("a connection to the API of the invoker").isNull();
			}
		}
	}

	/** The check is not an open endpoint: it needs a session JWT. */
	@Test
	void checkGivesStatus401WithoutABodyWhenTheRequestHasNoSessionJwt() {
		MvcTestResult check = mvc.post().uri(PATH).contentType(MediaType.APPLICATION_XML)
			.content(InvokerFiles.example()).exchange();

		assertThat(check).hasStatus(HttpStatus.UNAUTHORIZED).headers().hasHeaderSatisfying(
				HttpHeaders.WWW_AUTHENTICATE, values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(check).bodyText().isEmpty();
	}

	@Test
	void getGivesTheDefault10OfTheLimitOfTheInvokerSizeWhenTheDatabaseHasNoValue() {
		MvcTestResult read = SettingsRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath(field(MAX_SIZE, "value")).isEqualTo(10);
		assertThat(read).bodyJson().extractingPath(field(MAX_SIZE, "default")).isEqualTo(true);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 0, 13 })
	void patchGivesInvalidSettingsWhenTheLimitOfTheInvokerSizeIsOutsideOneToTwelve(int limit) {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				limitBody(limit));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo(MAX_SIZE);
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("invalid-value");
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 1, 12 })
	void patchGivesTheNewLimitOfTheInvokerSizeWhenTheValueIsOneToTwelve(int limit) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = SettingsRequests.change(mvc, admin, limitBody(limit));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(field(MAX_SIZE, "value")).isEqualTo(limit);
		assertThat(change).bodyJson().extractingPath(field(MAX_SIZE, "default")).isEqualTo(false);
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).bodyJson().extractingPath(field(MAX_SIZE, "value")).isEqualTo(limit);
	}

	private MvcTestResult check(String sessionJwt, byte[] file) {
		return mvc.post().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_XML).content(file).exchange();
	}

	/** The number of documents of each collection of the database, by the name of the collection. */
	private Map<String, Long> documentsOfEachCollection() {
		Map<String, Long> documents = new TreeMap<>();
		for (String collection : mongo.getCollectionNames()) {
			documents.put(collection, mongo.getCollection(collection).countDocuments());
		}
		return documents;
	}

	private static String limitBody(int limit) {
		return "{\"" + MAX_SIZE + "\": " + limit + "}";
	}

}
