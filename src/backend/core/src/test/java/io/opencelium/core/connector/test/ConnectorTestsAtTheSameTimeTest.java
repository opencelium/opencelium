package io.opencelium.core.connector.test;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Core does 3 connector tests at the same time for each OpenCelium user. Another test of the same user waits for the end
 * of 1 of them, and after 5 seconds it gets the status code 503 and {@code tests-busy}. Only 10 tests of a user can wait.
 * For all OpenCelium users together, 20 tests can run, and the next one gets the same response at once. A refused
 * test sends no request and keeps the stored result. The other requests of a user do not wait for its tests.
 * <p>
 * The test runs the application with Tomcat. The external system holds each answer of the path of the slow connectors
 * until the test releases it, and it answers the path of the fast connectors at once.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Timeout(60)
class ConnectorTestsAtTheSameTimeTest {

	private static final String BUSY = "tests-busy";

	private static final int TESTS_OF_A_USER = 3;

	private static final int WAITING_TESTS_OF_A_USER = 10;

	private static final int TESTS_OF_ALL_USERS = 20;

	private static final String SLOW = "/slow";

	private static final String FAST = "/fast";

	private static final String STATUS_PATH = "/status";

	/** The longest wait for the requests of the tests at the external system. */
	private static final Duration WAIT = Duration.ofSeconds(10);

	/** Shorter than the 5 seconds for which a test waits. */
	private static final Duration AT_ONCE = Duration.ofSeconds(4);

	private static FakeExternalSystem externalSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorTestsAtTheSameTimeTest.class, () -> dataDir);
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

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new FakeExternalSystem(2 * TESTS_OF_ALL_USERS);
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.close();
	}

	@BeforeEach
	void holdTheAnswersToTheSlowConnectors() {
		externalSystem.server().resetAll();
		externalSystem.server().stubFor(get(anyUrl()).willReturn(aResponse().withStatus(200)));
		externalSystem.holdAnswersTo(SLOW + STATUS_PATH);
	}

	@AfterEach
	void releaseTheAnswers() {
		externalSystem.release();
	}

	@Test
	void connectorTestGivesTestsBusyOnlyToTheSameUserWhile3TestsOfTheUserRun() throws Exception {
		Connectors own = connectorsOfANewUser();
		Connectors other = connectorsOfANewUser();
		HttpCalls.assertStatusAtOnce(test(own.owner(), own.fast()), 200, "the test before the others");
		Map<String, Object> stored = storedResultOf(own.owner(), own.fast());
		List<CompletableFuture<HttpResponse<String>>> running = startTests(own.owner(), own.slow(), TESTS_OF_A_USER);
		awaitSlowRequests(TESTS_OF_A_USER);

		List<CompletableFuture<HttpResponse<String>>> refused = new ArrayList<>(
				startTests(own.owner(), own.fast(), WAITING_TESTS_OF_A_USER));
		refused.add(test(own.owner(), "unknown"));

		HttpCalls.assertStatusAtOnce(test(other.owner(), other.fast()), 200, "the test of another user");
		HttpCalls.assertStatusAtOnce(http().send(own.owner(), "PATCH", ConnectorRequests.PATH + "/" + own.fast(),
				ConnectorRequests.MERGE_PATCH_JSON.toString(), "{ \"description\": \"The desk.\" }"), 200,
				"the change of a connector");
		HttpCalls.assertAllBusyAndOnlyOneAtOnce(refused, BUSY);
		// 1 of the test before the others, and 1 of the other user
		externalSystem.server().verify(2, getRequestedFor(urlPathEqualTo(FAST + STATUS_PATH)));
		assertThat(stored).as("the stored result before the refused tests").containsEntry("status", "ok");
		assertThat(storedResultOf(own.owner(), own.fast())).as("the stored result after them").isEqualTo(stored);

		externalSystem.release();
		assertAllOk(running);
	}

	@Test
	void connectorTestGivesTheResultWhenAnotherTestOfTheUserEndsDuringTheWait() throws Exception {
		Connectors own = connectorsOfANewUser();
		List<CompletableFuture<HttpResponse<String>>> running = startTests(own.owner(), own.slow(), TESTS_OF_A_USER);
		awaitSlowRequests(TESTS_OF_A_USER);

		CompletableFuture<HttpResponse<String>> waiting = test(own.owner(), own.fast());
		await("the test that waits").during(Duration.ofSeconds(1)).atMost(AT_ONCE).until(() -> !waiting.isDone());
		externalSystem.release();

		assertAllOk(List.of(waiting));
		assertAllOk(running);
	}

	@Test
	void connectorTestGivesTestsBusyAtOnceToTheNextUserWhile20TestsOfAllUsersRun() throws Exception {
		Connectors next = connectorsOfANewUser();
		List<Connectors> users = Stream.generate(this::connectorsOfANewUser)
			.limit(Math.ceilDiv(TESTS_OF_ALL_USERS, TESTS_OF_A_USER))
			.toList();
		List<CompletableFuture<HttpResponse<String>>> running = IntStream.range(0, TESTS_OF_ALL_USERS)
			.mapToObj(number -> users.get(number / TESTS_OF_A_USER))
			.map(user -> test(user.owner(), user.slow()))
			.toList();
		awaitSlowRequests(TESTS_OF_ALL_USERS);

		HttpResponse<String> refused = test(next.owner(), next.fast()).get(AT_ONCE.toSeconds(), TimeUnit.SECONDS);

		assertThat(refused.statusCode()).as("the test of the next user").isEqualTo(503);
		assertThat(JsonPath.<String>read(refused.body(), "$.code")).as("its error code").isEqualTo(BUSY);
		HttpCalls.assertStatusAtOnce(http().send(next.owner(), "GET", ConnectorRequests.PATH), 200,
				"the list of the next user");

		externalSystem.release();
		assertAllOk(running);
		HttpCalls.assertStatusAtOnce(test(next.owner(), next.fast()), 200, "the test after the end of the others");
	}

	/** Each refused test took a place before its refusal. */
	@Test
	void connectorTestGivesTheResultAtOnceWhenCoreRefusedMoreTestsBeforeThanAUserHasPlaces() throws Exception {
		Connectors own = connectorsOfANewUser();
		for (int number = 0; number <= TESTS_OF_A_USER; number++) {
			HttpCalls.assertStatusAtOnce(test(own.owner(), "unknown"), 404, "the test of an unknown connector");
		}

		HttpCalls.assertStatusAtOnce(test(own.owner(), own.fast()), 200, "the next test");
	}

	private List<CompletableFuture<HttpResponse<String>>> startTests(LoggedInUser user, String connectorKey, int number) {
		return IntStream.range(0, number).mapToObj(_ -> test(user, connectorKey)).toList();
	}

	private CompletableFuture<HttpResponse<String>> test(LoggedInUser user, String connectorKey) {
		return http().send(user, "POST", ConnectorRequests.PATH + "/" + connectorKey + "/test");
	}

	private static void awaitSlowRequests(int number) {
		await("the requests of the running tests").atMost(WAIT)
			.until(() -> externalSystem.server()
				.findAll(getRequestedFor(urlPathEqualTo(SLOW + STATUS_PATH)))
				.size() == number);
	}

	private static void assertAllOk(List<CompletableFuture<HttpResponse<String>>> tests) throws Exception {
		for (CompletableFuture<HttpResponse<String>> test : tests) {
			HttpResponse<String> response = HttpCalls.responseOf(test);
			assertThat(response.statusCode()).as("the status code of a test").isEqualTo(200);
			assertThat(JsonPath.<String>read(response.body(), "$.status")).as("the result of a test").isEqualTo("ok");
		}
	}

	private Map<String, Object> storedResultOf(LoggedInUser user, String connectorKey) {
		return JsonPath.read(LoginRequests.bodyOf(ConnectorRequests.read(mvc, user.sessionJwt(), connectorKey)),
				"$.test");
	}

	private HttpCalls http() {
		return new HttpCalls(port);
	}

	/** A new OpenCelium user with an invoker and 2 connectors of it, which differ in the path of their requests. */
	private Connectors connectorsOfANewUser() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, "status-desk.xml",
				InvokerFiles.statusDesk("{url}" + STATUS_PATH, true, ""));
		return new Connectors(owner, makeAConnector(owner, invokerKey, SLOW), makeAConnector(owner, invokerKey, FAST));
	}

	private String makeAConnector(LoggedInUser owner, String invokerKey, String path) {
		String body = ConnectorRequests
			.body("Status " + path.substring(1), invokerKey,
					Map.of("url", externalSystem.url() + path, "apiKey", "an-example-value"))
			.toString();
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body));
	}

	/**
	 * @param slow the key of the connector whose external system holds its answers
	 * @param fast the key of the connector whose external system answers at once
	 */
	private record Connectors(LoggedInUser owner, String slow, String fast) {

	}

}
