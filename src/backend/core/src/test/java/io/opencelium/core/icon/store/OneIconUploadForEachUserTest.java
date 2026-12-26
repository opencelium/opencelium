package io.opencelium.core.icon.store;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.IconRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.ImageFiles;

import static io.opencelium.core.testsupport.IconRequests.INVOKERS;
import static io.opencelium.core.testsupport.IconRequests.ME;
import static io.opencelium.core.testsupport.IconRequests.USERS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Core reads 1 icon upload at a time for each OpenCelium user. Core keeps the body of an upload, up to 5 MB, in memory
 * until it arrived in full, so a user with many slow uploads could fill the memory of core. Another upload of the same
 * user waits for the end of the first one, and after 5 seconds it gets the status code 503 and {@code icons-busy}. Only
 * 4 uploads of a user can wait. A refusal that needs no body, the read, the removal and other OpenCelium users do not
 * wait.
 * <p>
 * The test runs the application with Tomcat. The first upload is a connection that sends all bytes of a body of 5 MB
 * except the last one. The buffers of the connection hold less than that, so core reads the body when the send ends.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Timeout(60)
class OneIconUploadForEachUserTest {

	private static final int MAX_BODY_BYTES = 5_242_880;

	/** 1 upload more than the 4 that can wait. */
	private static final int UPLOADS = 5;

	private static final byte[] LARGE_PNG = ImageFiles.pngOfFileSize(200, 100, MAX_BODY_BYTES);

	private static final String MY_ICON = IconRequests.path(USERS, ME);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OneIconUploadForEachUserTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void uploadGivesIconsBusyOnlyToTheSameUserWhileCoreStillReadsAnUpload() throws Exception {
		LoggedInUser anna = aMember();
		LoggedInUser ben = aMember();

		try (Socket first = startAnUpload(anna)) {
			List<CompletableFuture<HttpResponse<String>>> uploads = Stream.generate(() -> upload(anna, MY_ICON))
				.limit(UPLOADS)
				.toList();

			assertThat(IconRequests.putPng(mvc, ben.sessionJwt(), USERS, ME, ImageFiles.png(100, 50)))
				.as("the upload of another user")
				.hasStatusOk();
			HttpCalls.assertAllBusyAndOnlyOneAtOnce(uploads, "icons-busy");

			first.getOutputStream().write(LARGE_PNG, MAX_BODY_BYTES - 1, 1);
			assertThat(new String(first.getInputStream().readNBytes(12), StandardCharsets.US_ASCII))
				.as("the start of the response to the first upload")
				.isEqualTo("HTTP/1.1 200");
		}

		assertThat(IconRequests.get(mvc, anna.sessionJwt(), USERS, ME)).as("the icon of the first upload")
			.hasStatusOk();
	}

	/** Each of these requests keeps no body in memory. */
	@Test
	void requestGivesItsAnswerAtOnceWhenItNeedsNoBodyWhileCoreStillReadsAnUpload() throws Exception {
		LoggedInUser anna = aMember();
		LoggedInUser ben = aMember();

		try (Socket _ = startAnUpload(anna)) {
			CompletableFuture<HttpResponse<String>> waiting = upload(anna, MY_ICON);

			HttpCalls.assertStatusAtOnce(upload(anna, IconRequests.path(INVOKERS, "unknown")), 404,
					"the upload for an unknown invoker");
			HttpCalls.assertStatusAtOnce(upload(anna, IconRequests.path(USERS, ben.userId())), 403,
					"the upload for another user");
			HttpCalls.assertStatusAtOnce(http().send(anna, "GET", MY_ICON), 404, "the read");
			HttpCalls.assertStatusAtOnce(http().send(anna, "DELETE", MY_ICON), 204, "the removal");
			LoginRequests.assertProblem(
					IconRequests.putPng(mvc, anna.sessionJwt(), USERS, ME, new byte[MAX_BODY_BYTES + 1]),
					HttpStatus.CONTENT_TOO_LARGE, "icon-too-large");
			assertThat(HttpCalls.responseOf(waiting).statusCode()).as("an upload that needs its body").isEqualTo(503);
		}
	}

	/** The body of the second upload is no image, so its refusal shows that core read it. */
	@Test
	void uploadGivesItsAnswerWhenTheConnectionOfTheFirstUploadEndsDuringTheWait() throws Exception {
		LoggedInUser anna = aMember();
		CompletableFuture<HttpResponse<String>> second;

		try (Socket _ = startAnUpload(anna)) {
			second = upload(anna, MY_ICON);
			assertThatThrownBy(() -> second.get(2, TimeUnit.SECONDS)).as("the second upload during the first one")
				.isInstanceOf(TimeoutException.class);
		}

		assertThat(HttpCalls.responseOf(second).statusCode()).as("the second upload").isEqualTo(415);
		assertThat(IconRequests.putPng(mvc, anna.sessionJwt(), USERS, ME, ImageFiles.png(100, 50)))
			.as("the next upload")
			.hasStatusOk();
	}

	/** Starts an upload of the own icon that needs only its last byte. */
	private Socket startAnUpload(LoggedInUser user) throws IOException {
		Socket connection = new Socket();
		connection.setSendBufferSize(65_536);
		connection.setSoTimeout((int) Duration.ofSeconds(20).toMillis());
		connection.connect(new InetSocketAddress(HttpCalls.SERVER_ADDRESS, port));
		connection.getOutputStream()
			.write(("PUT " + MY_ICON + " HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer " + user.sessionJwt()
					+ "\r\nContent-Type: image/png\r\nContent-Length: " + MAX_BODY_BYTES + "\r\n\r\n")
				.getBytes(StandardCharsets.US_ASCII));
		connection.getOutputStream().write(LARGE_PNG, 0, MAX_BODY_BYTES - 1);
		return connection;
	}

	/** An upload whose body is no image: core answers with 415 after it read the body. */
	private CompletableFuture<HttpResponse<String>> upload(LoggedInUser user, String path) {
		return http().send(user, "PUT", path, MediaType.IMAGE_PNG_VALUE, "no image");
	}

	private HttpCalls http() {
		return new HttpCalls(port);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
