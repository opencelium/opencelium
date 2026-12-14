package io.opencelium.core.invoker.edit;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The limit {@code invokers.max-size-mb} applies to the change of the full invoker with {@code PUT /api/invokers/{key}}
 * in the real servlet container, where 1 MB is 1,048,576 bytes. A body larger than the limit gets 413 and
 * {@code invoker-too-large}, also a body without the header {@code Content-Length}, and a body of exactly the limit is
 * read. A change whose invoker has an XML form larger than the limit gets 400 and {@code invalid-invoker}, with the
 * check error {@code invoker-too-large} in the field {@code errors}: the error is about the whole invoker, so its item
 * has no path and no line number. Core reads the limit at each change, so a change through the settings API applies to
 * the next change. The revision number comes before the size, so an old revision number with a body above the limit
 * gets 412. The change of 1 operation with {@code PUT /api/invokers/{key}/operations/{id}} and the change of some parts
 * with {@code PATCH /api/invokers/{key}} have the same limit for their body: 1 byte above it gets 413 and
 * {@code invoker-too-large}. Each refused change keeps nothing.
 * <p>
 * The test runs the application on a random port with Tomcat, so that a body goes in chunks without a length. The
 * login, the upload, the read and the change of the setting go through MockMvc, and the changes through HTTP. Each
 * request has a time limit, so a connection that stalls fails the test.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class InvokerChangeLimitsIntegrationTest {

	private static final String MAX_SIZE = "invokers.max-size-mb";

	private static final int MB = 1_048_576;

	/** The time limit of each request: a request without a response fails the test and does not stop the build. */
	private static final Duration TIMEOUT = Duration.ofSeconds(60);

	private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerChangeLimitsIntegrationTest.class, () -> dataDir);
	}

	@LocalServerPort
	int port;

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

	/** The spaces after the JSON object are a part of the body, and they do not change the invoker. */
	@Test
	void changeGivesTheChangedInvokerWhenTheBodyHasExactlyTheLimitOf1Mb() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		setLimit(1);

		HttpResponse<String> change = change(owner, key, read.etag(), padded(described(read.body()), MB), false);

		assertThat(change.statusCode()).as("the status code of the change").isEqualTo(HttpStatus.OK.value());
		assertThat(InvokerChanges.read(mvc, owner, key).etag()).as("the header ETag after the change").isEqualTo("\"2\"");
	}

	@Test
	void changeGivesInvokerTooLargeAndKeepsNothingWhenTheBodyInChunksIsOneByteAboveTheLimitOf1Mb() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		setLimit(1);

		HttpResponse<String> change = change(owner, key, read.etag(), padded(described(read.body()), MB + 1), true);

		assertProblem(change, HttpStatus.CONTENT_TOO_LARGE, "invoker-too-large");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	@Test
	void changeGivesInvokerTooLargeAndKeepsNothingWhenTheBodyWithItsLengthIsOneByteAboveTheLimitOf1Mb()
			throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		setLimit(1);

		HttpResponse<String> change = change(owner, key, read.etag(), padded(described(read.body()), MB + 1), false);

		assertProblem(change, HttpStatus.CONTENT_TOO_LARGE, "invoker-too-large");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/**
	 * Core examines the revision number before the size of the body, so a change with an old revision number gets 412
	 * and not 413.
	 */
	@Test
	void changeGivesRevisionMismatchWhenTheRevisionIsOldAndTheBodyIsAboveTheLimit() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		assertThat(InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(), described(read.body())))
			.as("the first change").hasStatusOk();
		InvokerChanges.Read afterTheFirst = InvokerChanges.read(mvc, owner, key);
		setLimit(1);

		HttpResponse<String> change = change(owner, key, read.etag(), padded(described(read.body()), MB + 1), true);

		assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		InvokerChanges.assertUnchanged(mvc, owner, key, afterTheFirst);
	}

	/** The same body as with the limit of 1 MB, so the setting and not a fixed limit gives the status code 413. */
	@Test
	void changeGivesTheChangedInvokerWhenTheBodyIsAbove1MbAndTheLimitIsTheDefaultOf10Mb() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		HttpResponse<String> change = change(owner, key, read.etag(), padded(described(read.body()), MB + 1), true);

		assertThat(change.statusCode()).as("the status code of the change").isEqualTo(HttpStatus.OK.value());
		assertThat(InvokerChanges.read(mvc, owner, key).etag()).as("the header ETag after the change").isEqualTo("\"2\"");
	}

	/**
	 * Each {@code &} of the description is 1 byte in the JSON form and 5 bytes in the XML form, {@code &amp;}. So the
	 * body is below the limit, and the XML form of the invoker is above it.
	 */
	@Test
	void changeGivesInvalidInvokerWithTheErrorInvokerTooLargeAndKeepsNothingWhenTheXmlFormIsAboveTheLimit()
			throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		setLimit(1);
		String body = InvokerChanges.withDescription(read.body(), "&".repeat(MB / 4));
		assertThat(body.getBytes(StandardCharsets.UTF_8).length).as("the size of the body").isLessThan(MB / 2);

		HttpResponse<String> change = change(owner, key, read.etag(), body.getBytes(StandardCharsets.UTF_8), false);

		assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-invoker");
		assertThat(JsonPath.<List<String>>read(change.body(), "$.errors[*].code")).as("the codes of the errors")
			.containsExactly(CheckErrorCode.INVOKER_TOO_LARGE.code());
		assertThat(JsonPath.<List<Map<String, Object>>>read(change.body(), "$.errors")).as("the fields of the error")
			.singleElement().satisfies(item -> assertThat(item).containsOnlyKeys("code", "message"));
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/** The body is the JSON form of the second operation of the read with a new name, and spaces after it. */
	@Test
	void changeOperationGivesInvokerTooLargeAndKeepsNothingWhenTheBodyWithItsLengthIsOneByteAboveTheLimitOf1Mb()
			throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		setLimit(1);
		ObjectNode operation = (ObjectNode) InvokerChanges.jsonOf(read.body()).get("operations").get(1).deepCopy();
		operation.put("name", "Open a ticket");

		HttpResponse<String> change = send(owner, "PUT", InvokerRequests.PATH + "/" + key + "/operations/createTicket",
				MediaType.APPLICATION_JSON_VALUE, read.etag(), padded(operation.toString(), MB + 1), false);

		assertProblem(change, HttpStatus.CONTENT_TOO_LARGE, "invoker-too-large");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/** The body is a valid merge patch of the description, and spaces after it. */
	@Test
	void patchGivesInvokerTooLargeAndKeepsNothingWhenTheBodyInChunksIsOneByteAboveTheLimitOf1Mb() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		setLimit(1);

		HttpResponse<String> change = send(owner, "PATCH", InvokerRequests.PATH + "/" + key,
				InvokerRequests.MERGE_PATCH_JSON.toString(), read.etag(),
				padded("{\"description\": \"The tickets of the help desk.\"}", MB + 1), true);

		assertProblem(change, HttpStatus.CONTENT_TOO_LARGE, "invoker-too-large");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	private void setLimit(int megabytes) {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				SettingsRequests.changeBody(MAX_SIZE, String.valueOf(megabytes)));
		assertThat(change).as("the change of the limit to %d MB", megabytes).hasStatusOk();
	}

	/**
	 * Sends the body as a change of the full invoker with the session JWT of the owner and the header
	 * {@code If-Match}.
	 *
	 * @param inChunks {@code true} to send the body without the header {@code Content-Length}
	 */
	private HttpResponse<String> change(LoggedInUser owner, String key, String ifMatch, byte[] body,
			boolean inChunks) throws IOException, InterruptedException {
		return send(owner, "PUT", InvokerRequests.PATH + "/" + key, MediaType.APPLICATION_JSON_VALUE, ifMatch, body,
				inChunks);
	}

	/**
	 * Sends the body as a change with the method to the path, with the session JWT of the owner, the media type and the
	 * header {@code If-Match}.
	 *
	 * @param path     the path of the change, with each value of the path in a form that needs no URL escape
	 * @param inChunks {@code true} to send the body without the header {@code Content-Length}
	 */
	private HttpResponse<String> send(LoggedInUser owner, String method, String path, String mediaType,
			String ifMatch, byte[] body, boolean inChunks) throws IOException, InterruptedException {
		HttpRequest.BodyPublisher publisher = inChunks
				? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))
				: HttpRequest.BodyPublishers.ofByteArray(body);
		return HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
			.timeout(TIMEOUT)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + owner.sessionJwt())
			.header(HttpHeaders.CONTENT_TYPE, mediaType)
			.header(HttpHeaders.IF_MATCH, ifMatch)
			.method(method, publisher)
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

	/** The JSON form with a new description, so that a kept change is a change of the invoker. */
	private static String described(String jsonForm) {
		return InvokerChanges.withDescription(jsonForm, "The tickets of the help desk.");
	}

	/**
	 * @param jsonForm a JSON form in ASCII
	 * @param bytes    the size of the body, at least the size of the JSON form
	 * @return the JSON form with spaces after it, so that the body has exactly the number of bytes
	 */
	private static byte[] padded(String jsonForm, int bytes) {
		byte[] text = jsonForm.getBytes(StandardCharsets.US_ASCII);
		assertThat(text.length).as("the size of the JSON form").isLessThanOrEqualTo(bytes);
		byte[] body = new byte[bytes];
		System.arraycopy(text, 0, body, 0, text.length);
		Arrays.fill(body, text.length, bytes, (byte) ' ');
		return body;
	}

}
