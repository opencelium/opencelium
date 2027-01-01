package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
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
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.havingExactly;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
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

	@BeforeEach
	void forgetTheEarlierRequests() {
		external.server().resetRequests();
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

	/// The values have each text that gets an escape, so the external system must get the texts of the old file.
	@Test
	void runSendsTheHeaderTheQueryAndTheBodyOfTheOldRequestWhenTheWorkflowComesFromAnOldFile() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode method = withPost(OldTemplateFiles.withFields(OldTemplateFiles.withHeader(
				OldTemplateFiles.withEndpoint(OldTemplateFiles.method("0", "tickets.make"),
						"{url}/tickets/id:4711?tag=a&tag=b&note=see%20%7B%23draft%7D"),
				"{ \"X-Api-Key\": \"{apiKey}\", \"X-Note\": \"see {#draft}\" }"),
				"{ \"title\": \"see {#draft}\", \"count\": 5 }"));

		Map<String, Object> run = runOf(owner, OldTemplateFiles.withSteps(method));

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		external.server().verify(1, anyRequestedFor(anyUrl()));
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/tickets/id:4711"))
			.withQueryParam("tag", havingExactly("a", "b"))
			.withQueryParam("note", equalTo("see {#draft}"))
			.withHeader("X-Api-Key", matching("Key-.+"))
			.withHeader("X-Note", equalTo("see {#draft}"))
			.withRequestBody(equalToJson("{ \"title\": \"see {#draft}\", \"count\": 5 }")));
	}

	@Test
	void runStopsBeforeTheRequestOfTheNodeWhenItsOldHeaderAuthorizationWasTyped() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode withATypedCredential = OldTemplateFiles.withHeader(
				withPost(OldTemplateFiles.withEndpoint(OldTemplateFiles.method("1", "objects.make"), "{url}/objects")),
				"{ \"Authorization\": \"Basic abc\" }");

		Map<String, Object> run = runOf(owner,
				OldTemplateFiles.withSteps(withPost(OldTemplateFiles.method("0", "tickets.make")), withATypedCredential));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).as("the error of the run").containsEntry("alias", "script_1")
			.containsEntry("path", "/draft/nodes/script_1")
			.containsEntry("code", "script-failed");
		assertThat(nodesOf(run).get("tickets_make_1")).as("the node before the stop script")
			.containsEntry("state", "done");
		assertThat(nodesOf(run).get("objects_make_1")).as("the node after the stop script")
			.isEqualTo(Map.of("state", "not-started"));
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/tickets")));
		external.server().verify(0, anyRequestedFor(urlPathEqualTo("/objects")));
	}

	/// The database keeps 34 digits of a number, so a save refuses the field.
	@Test
	void runStopsWithoutTheRequestOfTheNodeWhenAFieldOfItsBodyHasAStopScript() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode method = withPost(OldTemplateFiles.withFields(OldTemplateFiles.method("0", "tickets.make"),
				"{ \"title\": \"New\", \"id\": 12345678901234567890123456789012345 }"));

		Map<String, Object> run = runOf(owner, OldTemplateFiles.withSteps(method));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).as("the error of the run").containsEntry("alias", "tickets_make_1")
			.containsEntry("path", "/draft/nodes/tickets_make_1/request/body/id/$oc_script")
			.containsEntry("code", "script-failed");
		external.server().verify(0, anyRequestedFor(anyUrl()));
	}

	private static ObjectNode withPost(ObjectNode method) {
		((ObjectNode) method.get("request")).put("method", "POST");
		return method;
	}

	private Map<String, Object> runOf(LoggedInUser owner, ObjectNode file) {
		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, owner.sessionJwt(), file.toString());
		return RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(),
				useOf(owner, WorkflowTemplateRequests.keyOf(upload)));
	}

	private String useOf(LoggedInUser owner, String template) {
		String connector = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner,
				ConnectorRequests.uploadTheConnectorDesk(mvc, owner), "Desk Berlin", Map.of("url", external.url()));
		return WorkflowRequests.keyOf(WorkflowTemplateRequests.use(mvc, owner.sessionJwt(), template,
				WorkflowTemplateRequests.useBody("Sync " + UUID.randomUUID(), Map.of("connector_1", connector))
					.toString()));
	}

}
