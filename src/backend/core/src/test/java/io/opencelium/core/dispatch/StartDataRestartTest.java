package io.opencelium.core.dispatch;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredStartData;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// The application of the test class only takes the call: 2 runs of another workflow have its turns. The instance that
/// starts after the call knows the start data only from the database.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class StartDataRestartTest {

	private static final String MESSAGES = "/messages";

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, StartDataRestartTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	RecordedJobMessages jobMessages;

	private FakeExternalSystem external;

	@BeforeEach
	void startTheExternalSystemAndHoldTheTurnsOfTheApplication() {
		external = new FakeExternalSystem();
		external.server().stubFor(any(anyUrl()).willReturn(noContent()));
		RunRequests.holdTheTurns(mvc, jobMessages);
	}

	@AfterEach
	void letTheTurnsGoAndStopTheExternalSystem() {
		jobMessages.letGo();
		external.close();
	}

	@Test
	void theRequestOfANodeHasTheValuesOfTheCallWhenCoreStartsAgainDuringTheWait() throws Exception {
		Webhook webhook = aWebhook("""
				{ "host": "{#webhook.query.$.host}", "tags": "{#webhook.query.$.tag}",
				  "event": "{#webhook.header.$.X-Event}", "id": "{#webhook.body.$.ticket.id}",
				  "all": "{#webhook.body}" }""");
		HttpResponse<String> call = new WebhookCalls(port).send("POST",
				webhook.callPath() + "?host=srv1&tag=a&tag=b",
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey(), "Content-Type", "application/json", "X-Event",
						"ticket-created"),
				"{ \"ticket\": { \"id\": 4711, \"title\": \"Größe\" } }");
		String run = WebhookCalls.runOf(call);
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run before the restart")
			.containsEntry("state", "waiting");

		RecordedJobMessages ofTheNextInstance = new RecordedJobMessages();
		try (ConfigurableApplicationContext _ = CoreStartup.runAsAnInstance(Clock.systemUTC(), dataDir,
				LocalMongo.uriFor(StartDataRestartTest.class), ofTheNextInstance)) {
			assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run after the restart")
				.containsEntry("errors", List.of())
				.containsEntry("state", "completed");
		}

		assertThat(ofTheNextInstance.runs()).as("the runs of the next instance").containsExactly(run);
		assertThat(external.server().findAll(postRequestedFor(urlPathEqualTo(MESSAGES)))).as("the requests of the node")
			.singleElement()
			.extracting(LoggedRequest::getBodyAsString)
			.extracting(WorkflowRequests::fieldsOf)
			.isEqualTo(WorkflowRequests.fieldsOf("""
					{ "host": "srv1", "tags": [ "a", "b" ], "event": "ticket-created", "id": 4711,
					  "all": { "ticket": { "id": 4711, "title": "Größe" } } }"""));
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(StoredStartData.runs(mongo)).as("the runs with stored start data")
				.isEmpty());
	}

	private Webhook aWebhook(String bodyOfTheNode) {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt,
				WorkflowFixture.withNode("notify_1", "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \""
						+ external.url() + MESSAGES + "\", \"request\": { \"body\": " + bodyOfTheNode + " } }")
					.put("name", "Notify " + UUID.randomUUID())
					.toString()));
		return WebhookCalls.make(mvc, sessionJwt, workflow, "link-and-key");
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
