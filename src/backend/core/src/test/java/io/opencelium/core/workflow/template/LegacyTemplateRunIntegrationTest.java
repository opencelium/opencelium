package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.OldTemplateFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class LegacyTemplateRunIntegrationTest {

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LegacyTemplateRunIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 4711 }")));
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	/// The old file starts with a webhook step, which has no equal part in a workflow.
	@Test
	void runStopsAtTheStopScriptWithoutARequestWhenTheWorkflowComesFromAnOldFile() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode file = OldTemplateFiles.withSteps(OldTemplateFiles.webhook("0", "start.billing"),
				OldTemplateFiles.method("1", "tickets.read"));

		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, owner.sessionJwt(), file.toString());
		String template = WorkflowTemplateRequests.keyOf(upload);
		MvcTestResult read = WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), template);
		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), useOf(owner, template));

		List<Map<String, Object>> warnings = JsonPath.read(LoginRequests.bodyOf(upload), "$.warnings");
		assertThat(warnings).as("the warnings of the upload").isNotEmpty()
			.allSatisfy(warning -> assertThat(warning).containsEntry("code", "stop-script")
				.containsOnlyKeys("alias", "path", "code", "message"));
		assertThat(warnings).extracting(warning -> warning.get("alias")).contains("script_1");
		assertThat(read).as("the read of the workflow template").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read").containsEntry("warnings", List.of());
		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).as("the error of the run").containsEntry("alias", "script_1")
			.containsEntry("path", "/draft/nodes/script_1")
			.containsEntry("code", "script-failed")
			.containsEntry("error", "Error");
		assertThat(nodesOf(run).get("tickets_read_1")).as("the node after the stop script")
			.isEqualTo(Map.of("state", "not-started"));
		external.server().verify(0, anyRequestedFor(anyUrl()));
	}

	private String useOf(LoggedInUser owner, String template) {
		String connector = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner,
				ConnectorRequests.uploadTheConnectorDesk(mvc, owner), "Desk Berlin", Map.of("url", external.url()));
		return WorkflowRequests.keyOf(WorkflowTemplateRequests.use(mvc, owner.sessionJwt(), template,
				WorkflowTemplateRequests.useBody("Sync " + UUID.randomUUID(), Map.of("connector_1", connector))
					.toString()));
	}

}
