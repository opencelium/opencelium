package io.opencelium.core.invoker.store;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.UserFixture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The limits of an upload to {@code POST /api/invokers} in the real servlet container: an upload that breaks a limit
 * gets its error response in the problem-details form, and core keeps no invoker of it. A request of more than 20 MB
 * gets 413 and {@code upload-too-large}; a request with more than 100 invoker files gets 400 and
 * {@code invoker-file-count}, also far above 100, and a request with exactly 100 invoker files keeps 100 invokers. A
 * request below 20 MB passes the servlet container, so a file of 19 MB gets its item {@code invalid} with the error of
 * the limit of the setting {@code invokers.max-size-mb}. A text part is no invoker file: a text part above the form
 * limit of Tomcat, 8192 bytes, gets 400 and {@code upload-file-mix} like a small one.
 * <p>
 * The test runs the application on a random port with Tomcat, because the multipart limits of MockMvc are not the
 * limits of the servlet container. Each request has a time limit, so a connection that stalls fails the test.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class InvokerUploadLimitsIntegrationTest {

	private static final String COLLECTION = "invokers";

	private static final int MB = 1_048_576;

	private static final int MAX_FILES = 100;

	/** The time limit of each request: a request without a response fails the test and does not stop the build. */
	private static final Duration TIMEOUT = Duration.ofSeconds(60);

	private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerUploadLimitsIntegrationTest.class, () -> dataDir);
	}

	@LocalServerPort
	int port;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void uploadGivesInvokerFileCountAndKeepsNothingWhenTheRequestHas101Files() throws Exception {
		User user = logInANewUser();

		HttpResponse<String> upload = upload(user, multipart(examples(MAX_FILES + 1)), false);

		assertProblem(upload, HttpStatus.BAD_REQUEST, "invoker-file-count");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	/** Far above the limit of the parts of the servlet container, the response is the same as for 101 files. */
	@Test
	void uploadGivesInvokerFileCountAndKeepsNothingWhenTheRequestHas150Files() throws Exception {
		User user = logInANewUser();

		HttpResponse<String> upload = upload(user, multipart(examples(150)), false);

		assertProblem(upload, HttpStatus.BAD_REQUEST, "invoker-file-count");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	@Test
	void uploadGivesCreatedForEachFileWhenTheRequestHasExactly100Files() throws Exception {
		User user = logInANewUser();

		HttpResponse<String> upload = upload(user, multipart(examples(MAX_FILES)), false);

		assertThat(upload.statusCode()).as("the status code of the upload").isEqualTo(HttpStatus.OK.value());
		assertThat(JsonPath.<List<String>>read(upload.body(), "$[*].result")).as("the results of the items")
			.hasSize(MAX_FILES).containsOnly("created");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isEqualTo(MAX_FILES);
	}

	@Test
	void uploadGivesUploadTooLargeAndKeepsNothingWhenTheRequestHasAFileOf21Mb() throws Exception {
		User user = logInANewUser();
		List<FilePart> files = List.of(new FilePart("big.xml", InvokerFiles.exampleOfSize(21 * MB)));

		HttpResponse<String> upload = upload(user, multipart(files), true);

		assertProblem(upload, HttpStatus.CONTENT_TOO_LARGE, "upload-too-large");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	/**
	 * The request is below 20 MB, so the servlet container passes it, and the file is above the default limit of the
	 * setting, 10 MB.
	 */
	@Test
	void uploadGivesInvalidWithOnlyInvokerTooLargeAndKeepsNothingWhenTheRequestHasAFileOf19Mb() throws Exception {
		User user = logInANewUser();
		List<FilePart> files = List.of(new FilePart("big.xml", InvokerFiles.exampleOfSize(19 * MB)));

		HttpResponse<String> upload = upload(user, multipart(files), false);

		assertThat(upload.statusCode()).as("the status code of the upload").isEqualTo(HttpStatus.OK.value());
		JSONAssert.assertEquals("[" + UploadItems.tooLarge("big.xml") + "]", upload.body(), JSONCompareMode.STRICT);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	/**
	 * Tomcat counts the text parts of a multipart request against its form limit, and it refuses the parts of this
	 * request with an error of its own.
	 */
	@Test
	void uploadGivesUploadFileMixAndKeepsNothingWhenATextPartIsOneByteAboveTheFormLimit() throws Exception {
		User user = logInANewUser();
		byte[] text = new byte[8192 + 1];
		Arrays.fill(text, (byte) 'x');
		List<FilePart> parts = List.of(examples(1).getFirst(), new FilePart(null, text));

		HttpResponse<String> upload = upload(user, multipart(parts), false);

		assertProblem(upload, HttpStatus.BAD_REQUEST, "upload-file-mix");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	/** Each file is below 20 MB, so only the size of the whole request breaks the limit. */
	@Test
	void uploadGivesUploadTooLargeAndKeepsNothingWhenTwoFilesTogetherAreLargerThan20Mb() throws Exception {
		User user = logInANewUser();
		int half = 21 * MB / 2;
		List<FilePart> files = List.of(new FilePart("first.xml", InvokerFiles.exampleOfSize(half)),
				new FilePart("second.xml", InvokerFiles.exampleOfSize(half)));

		HttpResponse<String> upload = upload(user, multipart(files), true);

		assertProblem(upload, HttpStatus.CONTENT_TOO_LARGE, "upload-too-large");
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isZero();
	}

	/**
	 * Stores a new OpenCelium user with the role {@code MEMBER} and logs it in over HTTP, so that the cases of the class
	 * keep their invokers apart.
	 */
	private User logInANewUser() throws IOException, InterruptedException {
		String username = "user" + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
		String password = "Pw-" + UUID.randomUUID();
		String userId = UserFixture.aUser(username, password).withRoles(Roles.MEMBER).storeIn(tenantRunner, documents)
			.id();
		HttpResponse<String> login = HTTP.send(HttpRequest.newBuilder(uri(LoginRequests.LOGIN_PATH)).timeout(TIMEOUT)
			.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
			.POST(HttpRequest.BodyPublishers.ofString(LoginRequests.loginBody(username, password)))
			.build(), HttpResponse.BodyHandlers.ofString());
		assertThat(login.statusCode()).as("the status code of the login").isEqualTo(HttpStatus.OK.value());
		return new User(userId, JsonPath.read(login.body(), "$.sessionJwt"));
	}

	/**
	 * Sends the multipart body as an upload with the session JWT of the user.
	 * <p>
	 * A body above the limit goes without a length, in chunks: Tomcat then stops to read at the limit, and it reads and
	 * drops only the rest of about 1 MB after the response. With a length, Tomcat refuses at once and closes the
	 * connection without a read of the body, and the client can lose the response while it still sends.
	 *
	 * @param inChunks {@code true} to send the body without the header {@code Content-Length}
	 */
	private HttpResponse<String> upload(User user, Multipart body, boolean inChunks)
			throws IOException, InterruptedException {
		HttpRequest.BodyPublisher publisher = inChunks
				? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body.bytes()))
				: HttpRequest.BodyPublishers.ofByteArray(body.bytes());
		return HTTP.send(HttpRequest.newBuilder(uri(InvokerRequests.PATH)).timeout(TIMEOUT)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + user.sessionJwt())
			.header(HttpHeaders.CONTENT_TYPE, MediaType.MULTIPART_FORM_DATA_VALUE + "; boundary=" + body.boundary())
			.POST(publisher)
			.build(), HttpResponse.BodyHandlers.ofString());
	}

	/**
	 * The response is an error in the problem-details form, with the status code in the status line and in the body,
	 * and the error code in the field {@code code}.
	 */
	private static void assertProblem(HttpResponse<String> response, HttpStatus status, String code) {
		assertThat(response.statusCode()).as("the status code").isEqualTo(status.value());
		assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).as("the media type")
			.hasValueSatisfying(type -> assertThat(MediaType.parseMediaType(type)
				.isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue());
		assertThat((Integer) JsonPath.read(response.body(), "$.status")).as("the status in the body")
			.isEqualTo(status.value());
		assertThat((String) JsonPath.read(response.body(), "$.code")).as("the error code").isEqualTo(code);
	}

	private long keptInvokersOf(User user) {
		return mongo.getCollection(COLLECTION).countDocuments(new Document("owner", user.userId()));
	}

	private URI uri(String path) {
		return URI.create("http://localhost:" + port + path);
	}

	/** Valid invoker files, each with its own file name and its own invoker name. */
	private static List<FilePart> examples(int count) {
		List<FilePart> files = new ArrayList<>(count);
		for (int number = 1; number <= count; number++) {
			String file = InvokerFiles.example()
				.replace("<name>Example Desk</name>", "<name>Example Desk " + number + "</name>");
			files.add(new FilePart("desk-" + number + ".xml", file.getBytes(StandardCharsets.UTF_8)));
		}
		return files;
	}

	/**
	 * A multipart body with 1 part for each file, in the part {@value InvokerRequests#FILE_PART}. A file without a name
	 * is a text part.
	 */
	private static Multipart multipart(List<FilePart> files) {
		String boundary = "oc" + UUID.randomUUID().toString().replace("-", "");
		ByteArrayOutputStream body = new ByteArrayOutputStream();
		for (FilePart file : files) {
			String head = file.name() == null ? "\r\n"
					: "; filename=\"" + file.name() + "\"\r\nContent-Type: " + MediaType.APPLICATION_XML_VALUE + "\r\n";
			body.writeBytes(("--" + boundary + "\r\n"
					+ "Content-Disposition: form-data; name=\"" + InvokerRequests.FILE_PART + "\"" + head + "\r\n")
				.getBytes(StandardCharsets.US_ASCII));
			body.writeBytes(file.content());
			body.writeBytes("\r\n".getBytes(StandardCharsets.US_ASCII));
		}
		body.writeBytes(("--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
		return new Multipart(boundary, body.toByteArray());
	}

	/**
	 * @param name    the file name, or {@code null} for a text part
	 * @param content the bytes of the file
	 */
	private record FilePart(String name, byte[] content) {

	}

	/**
	 * @param boundary the boundary of the parts
	 * @param bytes    the whole body
	 */
	private record Multipart(String boundary, byte[] bytes) {

	}

	/**
	 * @param userId     the ID of the OpenCelium user
	 * @param sessionJwt the session JWT of its login
	 */
	private record User(String userId, String sessionJwt) {

		@Override
		public String toString() {
			return "User[userId=" + userId + "]";
		}

	}

}
