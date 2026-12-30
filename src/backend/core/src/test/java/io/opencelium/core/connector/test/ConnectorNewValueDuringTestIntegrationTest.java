package io.opencelium.core.connector.test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorNewValueDuringTestIntegrationTest {

	private static final String OLD_TOKEN_PATH = "/tenant-7/oauth/token";

	private static final String OLD_STATUS_PATH = "/tenant-7/status";

	private static final String NEW_TOKEN_PATH = "/tenant-8/oauth/token";

	private static final String NEW_STATUS_PATH = "/tenant-8/status";

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorNewValueDuringTestIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private final String oldToken = "Token-" + UUID.randomUUID();

	private final String newToken = "Token-" + UUID.randomUUID();

	private LoggedInUser owner;

	private String variable;

	private String connector;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void aConnectorWithATokenOfTheTenantInTheGlobalVariable() {
		external.server().resetAll();
		external.server().stubFor(get(anyUrl()).willReturn(ok()));
		answerTheToken(OLD_TOKEN_PATH, oldToken);
		answerTheToken(NEW_TOKEN_PATH, newToken);
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String name = GlobalVariableRequests.aName();
		variable = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"tenant-7\"").toString()));
		String invoker = InvokerChanges.upload(mvc, owner, "token-desk.xml",
				InvokerFiles.tokenDeskWithLifetime("{url}/oauth/token", "3600"));
		connector = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Token Prod", invoker,
						Map.of("url", external.url() + "/{#global." + name + "}", "clientSecret",
								"Secret-" + UUID.randomUUID()))
					.toString()));
	}

	/// Core writes the connector session after the response of the token and the test result after the one of the
	/// status, so the new value comes before the 2 writes or between them.
	@ParameterizedTest(name = "during the request {0}")
	@ValueSource(strings = { OLD_TOKEN_PATH, OLD_STATUS_PATH })
	void readShowsNotTestedAndTheNextTestUsesNoKeptValueWhenTheVariableGetsANewValueDuringATest(String heldPath)
			throws Exception {
		MvcTestResult during = testWithANewValueDuring(heldPath);

		assertOk("the test during the change", during);
		assertThat(requests()).as("the requests of the test during the change")
			.containsExactly("POST " + OLD_TOKEN_PATH, "GET " + OLD_STATUS_PATH);
		assertThat(statusInTheRead("$.test.status")).as("the test result in the read").isEqualTo("not-tested");
		assertThat(statusInTheRead("$.session.status")).as("the connector session in the read").isEqualTo("none");
		assertThat(statusInTheList()).as("the test result in the list").isEqualTo("not-tested");
		external.server().resetRequests();

		MvcTestResult next = test();

		assertOk("the next test", next);
		assertThat(requests()).as("the requests of the next test")
			.containsExactly("POST " + NEW_TOKEN_PATH, "GET " + NEW_STATUS_PATH);
		assertThat(external.server().findAll(getRequestedFor(urlPathEqualTo(NEW_STATUS_PATH))))
			.extracting(request -> request.getHeader(HttpHeaders.AUTHORIZATION))
			.containsExactly("Bearer " + newToken);
		assertThat(statusInTheRead("$.test.status")).as("the test result after the next test").isEqualTo("ok");
		assertThat(statusInTheRead("$.session.status")).as("the connector session after the next test")
			.isEqualTo("active");
	}

	private MvcTestResult testWithANewValueDuring(String heldPath) throws Exception {
		external.holdAnswersTo(heldPath);
		try {
			CompletableFuture<MvcTestResult> running = CompletableFuture.supplyAsync(this::test,
					Thread::startVirtualThread);
			await().atMost(LONGEST_WAIT)
				.failFast("the test ended before the held request", running::isDone)
				.until(() -> external.server().findAll(anyRequestedFor(urlPathEqualTo(heldPath))).size() == 1);
			assertThat(GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable, "\"1\"",
					"{\"value\": \"tenant-8\"}"))
				.as("the change of the global variable").hasStatusOk();
			external.release();
			return running.get(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS);
		}
		finally {
			external.release();
		}
	}

	private static void answerTheToken(String path, String token) {
		external.server()
			.stubFor(post(urlPathEqualTo(path)).willReturn(okJson("{\"access_token\": \"" + token + "\"}")));
	}

	private static List<String> requests() {
		return external.server().findAll(anyRequestedFor(anyUrl()))
			.stream()
			.map(request -> request.getMethod().getName() + " " + request.getUrl())
			.toList();
	}

	private static void assertOk(String description, MvcTestResult test) {
		assertThat(test).as(description).hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").as(description).isEqualTo("ok");
	}

	private String statusInTheRead(String path) {
		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), connector);
		assertThat(read).as("the read of the connector").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(read), path);
	}

	private String statusInTheList() {
		MvcTestResult list = ConnectorRequests.list(mvc, owner.sessionJwt());
		assertThat(list).as("the list of the connectors").hasStatusOk();
		List<String> statuses = JsonPath.read(LoginRequests.bodyOf(list),
				"$[?(@.key == '" + connector + "')].test.status");
		assertThat(statuses).as("the test results of the connector in the list").hasSize(1);
		return statuses.getFirst();
	}

	private MvcTestResult test() {
		return ConnectorRequests.test(mvc, owner.sessionJwt(), connector);
	}

}
