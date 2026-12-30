package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOfAFailed;
import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class RunConnectorReferenceLimitIntegrationTest {

	/// Each connector has 100 references, so a value of 60,000 characters gives the run 108,000,000 characters.
	private static final int CONNECTORS = 18;

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunConnectorReferenceLimitIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private LoggedInUser owner;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void anOwnerAndAnExternalSystemThatAnswers200() {
		external.server().resetAll();
		external.server().stubFor(get(anyUrl()).willReturn(okJson("{}")));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/// The stored connectors stay the same: only the value of the global variable is short or long.
	@Test
	void readGivesJobMessageTooLargeAndNoRequestGoesOutWhenTheFilledValuesOfAllConnectorsAreAboveTheLimit() {
		String name = GlobalVariableRequests.aName();
		String variable = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"blue\"").toString()));
		String workflow = makeAWorkflowWithTheConnectors("{#global." + name + "}");
		assertThat(run(workflow)).as("the run with the short value").containsEntry("state", "completed");
		external.server().resetRequests();
		assertThat(GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable, "\"1\"",
				"{\"value\": \"" + "x".repeat(60_000) + "\"}"))
			.as("the change of the global variable").hasStatusOk();

		List<Map<String, Object>> errors = errorsOfAFailed(run(workflow));

		assertThat(errors).extracting(error -> error.get("code")).containsExactly("job-message-too-large");
		assertThat((String) errors.getFirst().get("message")).contains("100 MB");
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	private String makeAWorkflowWithTheConnectors(String reference) {
		String invoker = InvokerChanges.upload(mvc, owner, "status-desk.xml",
				InvokerFiles.statusDesk("{url}/status", true, "<item name=\"team\" access=\"public\"/>"));
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int number = 1; number <= CONNECTORS; number++) {
			String connector = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
					ConnectorRequests.body("Desk " + number, invoker,
							Map.of("url", external.url(), "team", reference.repeat(100), "apiKey",
									"Key-" + UUID.randomUUID()))
						.toString()));
			nodes.put("getStatus_" + number, """
					{ "type": "operation", "connector": "%s", "operation": "getStatus", "method": "GET",
					  "url": "{url}/status", "request": { "header": { "X-Api-Key": "{apiKey}" } } }
					""".formatted(connector));
		}
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNodes(nodes).toString()));
	}

	private Map<String, Object> run(String workflow) {
		return RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);
	}

}
