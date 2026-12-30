package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@MongoIntegrationTest
@AutoConfigureMockMvc
class RunNewValueIntegrationTest {

	private static final Duration LONGEST_TURN = Duration.ofSeconds(10);

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunNewValueIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	RecordedJobMessages jobMessages;

	private LoggedInUser owner;

	private String variable;

	private String workflow;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void aWorkflowWithAConnectorThatHasTheGlobalVariable() {
		external.server().resetAll();
		external.server().stubFor(get(anyUrl()).willReturn(okJson("{}")));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String name = GlobalVariableRequests.aName();
		variable = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"blue\"").toString()));
		String connector = makeConnector("{#global." + name + "}");
		workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNode("getStatus_1", """
						{ "type": "operation", "connector": "%s", "operation": "getStatus", "method": "GET",
						  "url": "{url}/status", "request": { "header": { "X-Team": "{team}" } } }
						""".formatted(connector)).toString()));
	}

	@AfterEach
	void letEachHeldRunGoOn() {
		jobMessages.reset();
	}

	@Test
	void theExternalSystemGetsTheNewValueWhenTheRunStartsAfterTheNewValue() {
		assertCompleted(RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow));
		assertThatOneRequestHasTheTeam("blue");
		external.server().resetRequests();
		giveTheVariableTheValueRed();

		Map<String, Object> next = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);

		assertCompleted(next);
		assertThatOneRequestHasTheTeam("red");
	}

	/// Core gives the job message to the transport at the turn of the run, so the run is open while the transport holds
	/// it.
	@Test
	void theExternalSystemGetsTheOldValueWhenTheRunIsOpenAtTheNewValue() {
		jobMessages.hold();
		String open = RunRequests.startDuringAHold(mvc, jobMessages, owner.sessionJwt(), workflow);
		await().atMost(LONGEST_TURN).until(() -> jobMessages.numberOf(open) == 1);
		giveTheVariableTheValueRed();
		assertThat(external.server().getAllServeEvents()).as("the requests while the run is held").isEmpty();

		jobMessages.letGo();

		assertCompleted(RunRequests.awaitTheEnd(mvc, open));
		assertThatOneRequestHasTheTeam("blue");
	}

	private void giveTheVariableTheValueRed() {
		assertThat(GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable, "\"1\"", "{\"value\": \"red\"}"))
			.as("the change of the global variable").hasStatusOk();
	}

	private static void assertCompleted(Map<String, Object> run) {
		assertThat(errorsOf(run)).as("the errors of the run").isEmpty();
		assertThat(run).as("the run record").containsEntry("state", "completed");
	}

	private static void assertThatOneRequestHasTheTeam(String team) {
		assertThat(external.server().getAllServeEvents()).as("the requests of the run").hasSize(1);
		external.server().verify(1, getRequestedFor(urlEqualTo("/status")).withHeader("X-Team", equalTo(team)));
	}

	private String makeConnector(String team) {
		String invoker = InvokerChanges.upload(mvc, owner, "status-desk.xml",
				InvokerFiles.statusDesk("{url}/status", true, "<item name=\"team\" access=\"public\"/>"));
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", invoker,
						Map.of("url", external.url(), "team", team, "apiKey", "Key-" + UUID.randomUUID()))
					.toString()));
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
