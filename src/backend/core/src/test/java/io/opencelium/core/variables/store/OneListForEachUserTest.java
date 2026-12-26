package io.opencelium.core.variables.store;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.IntStream;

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
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Core sends 1 list of the global variables at a time to each OpenCelium user. The entries of a list stay in memory until
 * the full response is sent, so a client that opens many lists and stops reading could fill the memory of core. A second
 * list of the same user waits for the end of the first one, and after 5 seconds it gets the status code 503 and
 * {@code list-busy}. The list with {@code all=true} uses the same place. The other endpoints and other OpenCelium users do
 * not wait.
 * <p>
 * The test runs the application with Tomcat. The first list is a connection that reads only the start of a response of
 * about 9 MB, which is more than the buffers of the connection hold, so core cannot end the response.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Timeout(60)
class OneListForEachUserTest {

	private static final String LIST_BUSY = "list-busy";

	/** More than a make permits, so that the response is far larger than the buffers of each operating system. */
	private static final int ENTRIES = 1_000;

	private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

	@TempDir
	static Path dataDir;

	/** With the exact address, no other process of the machine can answer on the random port. */
	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OneListForEachUserTest.class, () -> dataDir);
		registry.add("server.address", () -> "127.0.0.1");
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
	void listGivesListBusyOnlyToTheSameUserWhileCoreStillSendsItsFirstList() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = makeALargeList(owner);

		try (Socket _ = startAListAndStopReading(owner)) {
			CompletableFuture<HttpResponse<String>> second = send(owner, "GET", "");
			CompletableFuture<HttpResponse<String>> head = send(owner, "HEAD", "");

			assertThat(send(other, "GET", "").get(4, TimeUnit.SECONDS).statusCode()).as("the list of another user")
				.isEqualTo(200);
			assertThat(send(owner, "GET", "/" + key).get(4, TimeUnit.SECONDS).statusCode())
				.as("the read of 1 global variable")
				.isEqualTo(200);
			HttpResponse<String> busy = second.get(20, TimeUnit.SECONDS);
			assertThat(busy.statusCode()).as("the second list").isEqualTo(503);
			assertThat(JsonPath.<String>read(busy.body(), "$.code")).as("the error code").isEqualTo(LIST_BUSY);
			assertThat(head.get(20, TimeUnit.SECONDS).statusCode()).as("the second list with HEAD").isEqualTo(503);
		}
	}

	@Test
	void listGivesTheEntriesWhenTheFirstListEndsDuringTheWait() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		makeALargeList(owner);
		CompletableFuture<HttpResponse<String>> second;

		try (Socket _ = startAListAndStopReading(owner)) {
			second = send(owner, "GET", "");
			assertThatThrownBy(() -> second.get(2, TimeUnit.SECONDS)).as("the second list during the first one")
				.isInstanceOf(TimeoutException.class);
		}

		HttpResponse<String> response = second.get(20, TimeUnit.SECONDS);
		assertThat(response.statusCode()).as("the second list").isEqualTo(200);
		assertThat(JsonPath.<Integer>read(response.body(), "$.length()")).as("its entries").isEqualTo(ENTRIES);
	}

	@Test
	void listOfTheTenantGivesListBusyWhenCoreStillSendsAListToTheTenantAdmin() throws Exception {
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		makeALargeList(admin);

		try (Socket _ = startAListAndStopReading(admin)) {
			assertThat(send(admin, "GET", "?all=true").get(20, TimeUnit.SECONDS).statusCode())
				.as("the list of the tenant")
				.isEqualTo(503);
		}
	}

	/** The refused request took the place before the examination of the role. */
	@Test
	void listGivesTheEntriesAtOnceWhenCoreRefusedTheListOfTheTenantBefore() throws Exception {
		LoggedInUser member = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		assertThat(send(member, "GET", "?all=true").get(4, TimeUnit.SECONDS).statusCode()).as("the list of the tenant")
			.isEqualTo(403);
		assertThat(send(member, "GET", "").get(4, TimeUnit.SECONDS).statusCode()).as("the next list").isEqualTo(200);
	}

	private CompletableFuture<HttpResponse<String>> send(LoggedInUser user, String method, String path) {
		URI uri = URI.create("http://127.0.0.1:" + port + GlobalVariableRequests.PATH + path);
		return HTTP.sendAsync(HttpRequest.newBuilder(uri)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + user.sessionJwt())
			.method(method, HttpRequest.BodyPublishers.noBody())
			.build(), HttpResponse.BodyHandlers.ofString());
	}

	/** Gives back the connection after the first character of the response, so core is sending the list then. */
	private Socket startAListAndStopReading(LoggedInUser user) throws IOException {
		Socket connection = new Socket();
		connection.setReceiveBufferSize(4_096);
		connection.setSoTimeout((int) Duration.ofSeconds(20).toMillis());
		connection.connect(new InetSocketAddress("127.0.0.1", port));
		connection.getOutputStream()
			.write(("GET " + GlobalVariableRequests.PATH + " HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer "
					+ user.sessionJwt() + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
		assertThat(connection.getInputStream().read()).as("the first character of the response").isEqualTo('H');
		return connection;
	}

	/**
	 * Gives the OpenCelium user {@value #ENTRIES} global variables with the largest description, workflow limit and
	 * addresses. 1 comes from the endpoint, and the others are copies of its document.
	 *
	 * @return the key of 1 of them
	 */
	private String makeALargeList(LoggedInUser owner) {
		String key = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.secretBody(GlobalVariableRequests.aName(), "Key-1", "https://chat.example.com")
					.toString()));
		Document stored = mongo.getCollection(GlobalVariableRequests.COLLECTION).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored global variable").isNotNull();
		List<String> workflows = IntStream.range(0, 100).mapToObj("%022d"::formatted).toList();
		List<String> addresses = IntStream.range(10, 30)
			.mapToObj(number -> "https://" + number + "." + "a".repeat(250) + ":65535")
			.toList();
		mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.insertMany(IntStream.range(1, ENTRIES)
				.mapToObj(copy -> new Document(stored).append("_id", key + "-" + copy)
					.append("name", stored.getString("name") + "-" + copy)
					.append("nameKey", stored.getString("nameKey") + "-" + copy)
					.append("description", "d".repeat(1_000))
					.append("workflows", workflows)
					.append("addresses", addresses))
				.toList());
		return key;
	}

}
