package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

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
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * A run uses the global variables that its nodes name, as they are at the start of the run.
 * <ul>
 * <li>A {@code request} node and an {@code operation} node get the value of a global variable with its JSON type.</li>
 * <li>A header of a {@code request} node gets a secret, also from an expression.</li>
 * <li>A secret whose addresses no longer have the address of its node, and a secret at another place, fail the run before
 * its first request. A save refuses these 2 mistakes, so the tests make them after the save.</li>
 * </ul>
 * An OpenCelium user owns the global variables, the connector and the workflow, and starts it. The default admin of the
 * setup reads the run record after the end of the run.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunVariablesIntegrationTest {

	private static final String STATUS = "/status";

	private static final String MESSAGES = "/messages";

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunVariablesIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private LoggedInUser owner;

	private final String token = "Token-" + UUID.randomUUID();

	private final String tokenName = GlobalVariableRequests.aName();

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheExternalSystem() {
		external.server().resetAll();
		external.server().stubFor(get(urlPathEqualTo(STATUS)).willReturn(okJson("{}")));
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@Test
	void theExternalSystemGetsTheSecretInTheHeadersAndEachOtherValueWithItsJsonTypeWhenARequestNodeNamesThem() {
		String limits = GlobalVariableRequests.aName();
		makeVariable(GlobalVariableRequests.secretBody(tokenName, token, external.url()));
		makeVariable(GlobalVariableRequests.body(limits, "{ \"max\": 5, \"teams\": [ \"Support\", null ] }"));

		Map<String, Object> run = run(make(Map.of("notify_1", """
				{ "type": "request", "method": "POST", "url": "SYSTEM/messages",
				  "request": { "header": { "Authorization": "Bearer {#global.TOKEN}",
				                           "X-Key": { "$oc_expr": "concat('Key ', {#global.TOKEN})" } },
				               "body": { "limits": "{#global.LIMITS}", "text": "At most {#global.LIMITS.$.max}" } } }
				""".replace("SYSTEM", external.url()).replace("TOKEN", tokenName).replace("LIMITS", limits))));

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(run).get("notify_1")).as("the node").containsEntry("state", "done")
			.containsEntry("statusCode", 204);
		external.server().verify(1, postRequestedFor(urlPathEqualTo(MESSAGES))
			.withHeader("Authorization", equalTo("Bearer " + token))
			.withHeader("X-Key", equalTo("Key " + token))
			.withRequestBody(equalToJson("""
					{ "limits": { "max": 5, "teams": [ "Support", null ] }, "text": "At most 5" }""")));
	}

	@Test
	void theExternalSystemGetsTheValueWhenAnOperationNodeNamesAGlobalVariable() {
		String team = GlobalVariableRequests.aName();
		makeVariable(GlobalVariableRequests.body(team, "\"Support & Sales\""));
		String connector = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk", InvokerChanges.upload(mvc, owner, "status-desk.xml",
						InvokerFiles.statusDesk("{url}/status", true, "")),
						Map.of("url", external.url(), "apiKey", token))
					.toString()));

		Map<String, Object> run = run(make(Map.of("getStatus_1", """
				{ "type": "operation", "connector": "%s", "operation": "getStatus", "method": "GET", "url": "{url}/status",
				  "request": { "query": { "team": "{#global.%s}" }, "header": { "X-Api-Key": "{apiKey}" } } }
				""".formatted(connector, team))));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		external.server().verify(1, getRequestedFor(urlPathEqualTo(STATUS))
			.withQueryParam("team", equalTo("Support & Sales"))
			.withHeader("X-Api-Key", equalTo(token)));
	}

	/**
	 * After the save, the owner removes the address of {@code notify_1} from the secret, and the stored body of
	 * {@code notify_2} gets the secret. The first node of the workflow is correct, and it must send nothing.
	 */
	@Test
	void readGivesBothMistakesAndNoRequestGoesOutWhenASecretIsAtAnIncorrectPlaceAndHasNoAddressOfAnotherNode() {
		String variable = makeVariable(
				GlobalVariableRequests.secretBody(tokenName, token, external.url(), external.localhostUrl()));
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getStatus_1", """
				{ "type": "request", "method": "GET", "url": "%s/status" }
				""".formatted(external.url()));
		nodes.put("notify_1", """
				{ "type": "request", "method": "POST", "url": "%s/messages",
				  "request": { "header": { "Authorization": "Bearer {#global.%s}" } } }
				""".formatted(external.url(), tokenName));
		nodes.put("notify_2", """
				{ "type": "request", "method": "POST", "url": "%s/messages", "request": { "body": { "text": "New" } } }
				""".formatted(external.localhostUrl()));
		String workflow = make(nodes);
		assertThat(GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable, "\"1\"",
				"{ \"addresses\": [ \"%s\" ] }".formatted(external.localhostUrl())))
			.as("the change of the addresses").hasStatusOk();
		StoredWorkflows.setField(mongo, workflow, "nodes.notify_2.request.body",
				new Document("text", "{#global." + tokenName + "}"));

		Map<String, Object> run = run(workflow);

		assertThat(run).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", null)
			.containsEntry("nodes",
					Map.of("getStatus_1", NOT_STARTED, "notify_1", NOT_STARTED, "notify_2", NOT_STARTED));
		assertThat(errorsOf(run)).as("the errors")
			.extracting(error -> error.get("alias"), error -> error.get("path"), error -> error.get("code"))
			.containsExactlyInAnyOrder(tuple("notify_1", "/draft/nodes/notify_1/url", "new-address"),
					tuple("notify_2", "/draft/nodes/notify_2/request/body/text", "secret-place"));
		assertThat(run.toString()).as("the run record").doesNotContain(token);
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	/** Makes the global variable of the owner, which core must keep, and gives its key. */
	private String makeVariable(ObjectNode body) {
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(), body.toString()));
	}

	/**
	 * Makes the workflow of the owner, which core must keep, and gives its key.
	 *
	 * @param nodes the JSON text of each node by its alias, in the order of the workflow
	 */
	private String make(Map<String, String> nodes) {
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withNodes(nodes).toString()));
	}

	/** Starts the workflow, and gives the run record after the end of the run. */
	private Map<String, Object> run(String workflow) {
		return RunRequests.awaitTheEnd(mvc, RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), workflow)));
	}

}
