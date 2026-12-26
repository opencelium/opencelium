package io.opencelium.core.invoker.store;

import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Core handles 1 invoker request at a time for each OpenCelium user, until it sent the full response. An invoker can need many
 * times the memory of its JSON text, so a client that opens many reads and stops reading could fill the memory of core.
 * Another request of the same user waits for the end of the first one, and after 5 seconds it gets the status code 503 and
 * {@code invokers-busy}. Only 10 requests of a user can wait. The delete, the access and other OpenCelium users do not
 * wait.
 * <p>
 * The test runs the application with Tomcat. The first request is a connection that reads only the start of a response of
 * about 9 MB, which is more than the buffers of the connection hold, so core cannot end the response.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Timeout(60)
class OneInvokerRequestForEachUserTest {

	private static final String BUSY = "invokers-busy";

	private static final String PATH = InvokerRequests.PATH;

	private static final String JSON = "application/json";

	/** The description of the large invoker, far larger than the buffers of each operating system. */
	private static final String LARGE_TEXT = "d".repeat(9_000_000);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OneInvokerRequestForEachUserTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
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

	@Test
	void eachRequestWithAFullInvokerGivesInvokersBusyOnlyToTheSameUserWhileCoreStillSendsARead() throws Exception {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String key = makeALargeInvoker(owner);
		String small = InvokerChanges.uploadExample(mvc, owner);
		String file = InvokerFiles.example();
		String jsonForm = InvokerFiles.exampleJsonForm();
		String upload = "--part\r\nContent-Disposition: form-data; name=\"" + InvokerRequests.FILE_PART
				+ "\"; filename=\"desk.xml\"\r\nContent-Type: application/xml\r\n\r\n" + file + "\r\n--part--\r\n";

		try (Socket _ = http().startAndStopReading(owner, PATH + "/" + key)) {
			List<CompletableFuture<HttpResponse<String>>> requests = List.of(
					http().send(owner, "GET", PATH),
					http().send(owner, "HEAD", PATH),
					http().send(owner, "GET", PATH + "?all=true"),
					http().send(owner, "GET", PATH + "/" + key),
					http().send(owner, "POST", InvokerRequests.CHECK_PATH, "application/xml", file),
					http().send(owner, "POST", PATH, "multipart/form-data; boundary=part", upload),
					http().send(owner, "POST", PATH, JSON, jsonForm),
					http().send(owner, "PUT", PATH + "/" + key, JSON, jsonForm),
					http().send(owner, "PUT", PATH + "/" + key + "/operations/getTicket", JSON, "{}"),
					http().send(owner, "PATCH", PATH + "/" + key, InvokerRequests.MERGE_PATCH_JSON.toString(),
							"{ \"description\": \"The tickets.\" }"),
					http().send(owner, "POST", InvokerRequests.DOWNLOAD_PATH, JSON, "{ \"all\": true }"));

			HttpCalls.assertStatusAtOnce(http().send(other, "GET", PATH), 200, "the list of another user");
			HttpCalls.assertStatusAtOnce(http().send(owner, "GET", PATH + "/" + key + "/access"), 200, "the access");
			HttpCalls.assertAllBusyAndOnlyOneAtOnce(requests, BUSY);
			HttpCalls.assertStatusAtOnce(http().send(owner, "DELETE", PATH + "/" + small), 204, "the delete");
		}

		List<Document> stored = mongo.getCollection("invokers")
			.find(new Document("owner", owner.userId()))
			.into(new ArrayList<>());
		assertThat(stored).as("the invokers of the owner").hasSize(1);
		assertThat(stored.getFirst().get("invoker", Document.class).getString("description")).as("the description")
			.hasSize(LARGE_TEXT.length());
	}

	/** A request that waits must keep no body in memory, so core answers before the full body of the upload arrives. */
	@Test
	void uploadGivesInvokersBusyBeforeItsBodyArrivesWhileCoreStillSendsARead() throws Exception {
		LoggedInUser owner = aMember();
		String key = makeALargeInvoker(owner);

		try (Socket _ = http().startAndStopReading(owner, PATH + "/" + key)) {
			int status = http().statusOfAMultipartRequestWithoutItsEnd(owner.sessionJwt(), "POST", PATH,
					Duration.ofSeconds(15));

			assertThat(status).as("the status code of the upload").isEqualTo(503);
		}
	}

	@Test
	void readGivesTheInvokerWhenTheFirstReadEndsDuringTheWait() throws Exception {
		LoggedInUser owner = aMember();
		String key = makeALargeInvoker(owner);
		CompletableFuture<HttpResponse<String>> second;

		try (Socket _ = http().startAndStopReading(owner, PATH + "/" + key)) {
			second = http().send(owner, "GET", PATH + "/" + key);
			assertThatThrownBy(() -> second.get(2, TimeUnit.SECONDS)).as("the second read during the first one")
				.isInstanceOf(TimeoutException.class);
		}

		HttpResponse<String> response = HttpCalls.responseOf(second);
		assertThat(response.statusCode()).as("the second read").isEqualTo(200);
		assertThat(JsonPath.<String>read(response.body(), "$.description")).as("its description")
			.hasSize(LARGE_TEXT.length());
	}

	/** Each refused request took the place before its refusal. */
	@Test
	void listGivesTheInvokersAtOnceWhenCoreRefusedTheRequestsBefore() throws Exception {
		LoggedInUser member = aMember();

		HttpCalls.assertStatusAtOnce(http().send(member, "GET", PATH + "?all=true"), 403, "the list of the tenant");
		HttpCalls.assertStatusAtOnce(http().send(member, "GET", PATH + "/unknown"), 404, "the read of an unknown key");
		HttpCalls.assertStatusAtOnce(http().send(member, "POST", InvokerRequests.DOWNLOAD_PATH, JSON, "{}"), 400,
				"the download without a key");
		HttpCalls.assertStatusAtOnce(http().send(member, "GET", PATH), 200, "the next list");
	}

	private HttpCalls http() {
		return new HttpCalls(port);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private String makeALargeInvoker(LoggedInUser owner) {
		String key = InvokerChanges.uploadExample(mvc, owner);
		mongo.getCollection("invokers")
			.updateOne(new Document("_id", key), new Document("$set", new Document("invoker.description", LARGE_TEXT)));
		return key;
	}

}
