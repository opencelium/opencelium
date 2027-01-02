package io.opencelium.core.workflow;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.StopScripts;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class OpenPlaceIntegrationTest {

	private static final String NAME = "/draft/nodes/createCI_1/request/body/Name";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final Map<String, Object> OPEN_NAME = Map.of("alias", "createCI_1", "path", NAME, "code",
			"stop-script", "cause", "xml-response", "message",
			"The value comes from an XML response, and a path reads only JSON.", "repair",
			"Read the full response as a text in an input of a script, for example {#getUser_1.rs.body.$}. Find the"
					+ " value in this text, and return it.");

	private static final Map<String, Object> OPEN_SCRIPT = Map.of("alias", "script_1", "path",
			"/draft/nodes/script_1", "code", "stop-script", "cause", "jump", "message", "A workflow has no jump.",
			"repair", "Build the same order with an IF or a LOOP. Then remove this script node.");

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OpenPlaceIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void makeAndReadNameEachOpenPlaceWithItsCauseAndItsRepairWhenAWorkflowHas2() {
		LoggedInUser owner = aMember();

		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), with2OpenPlaces().toString());
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), WorkflowRequests.keyOf(make));

		assertThat(read).as("the read").hasStatusOk();
		assertThat(warningsOf(make)).as("the warnings of the make")
			.containsExactlyInAnyOrder(OPEN_NAME, OPEN_SCRIPT);
		assertThat(warningsOf(read)).as("the warnings of the read").isEqualTo(warningsOf(make));
	}

	@Test
	void checkNamesEachOpenPlaceWithAndWithoutAWorkflowKeyWhenAWorkflowHas2() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = with2OpenPlaces();
		String key = makeWorkflow(owner, workflow);

		MvcTestResult ofANewWorkflow = WorkflowRequests.check(mvc, owner.sessionJwt(), workflow.toString());
		MvcTestResult ofTheStoredWorkflow = WorkflowRequests.check(mvc, owner.sessionJwt(),
				workflow.put("key", key).toString());

		for (MvcTestResult check : List.of(ofANewWorkflow, ofTheStoredWorkflow)) {
			assertThat(check).as("the check").hasStatusOk();
			assertThat(WorkflowRequests.fieldsOf(check)).as("the check").containsEntry("errors", List.of());
			assertThat(warningsOf(check)).as("the warnings of the check")
				.containsExactlyInAnyOrder(OPEN_NAME, OPEN_SCRIPT);
		}
	}

	@Test
	void changeNamesEachOpenPlaceWhenTheOwnerChangesAnotherPart() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = with2OpenPlaces();
		String key = makeWorkflow(owner, workflow);

		MvcTestResult put = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				workflow.put("description", "Each hour.").toString());
		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, SECOND_ETAG, """
				[ { "op": "replace", "path": "/description", "value": "Each night." } ]
				""");

		for (MvcTestResult change : List.of(put, patch)) {
			assertThat(change).as("the change").hasStatusOk();
			assertThat(warningsOf(change)).as("the warnings of the change")
				.containsExactlyInAnyOrder(OPEN_NAME, OPEN_SCRIPT);
		}
	}

	@Test
	void readNamesEachOpenPlaceWhenTheReaderHasOnlyTheAccessLevelView() {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String key = makeWorkflow(owner, with2OpenPlaces());
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, reader), "view")))
			.as("the share")
			.hasStatusOk();

		MvcTestResult read = WorkflowRequests.read(mvc, reader.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk();
		assertThat(warningsOf(read)).containsExactlyInAnyOrder(OPEN_NAME, OPEN_SCRIPT);
	}

	@Test
	void changeNamesOnlyTheOtherOpenPlaceWhenTheOwnerRepairsOneWithPut() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = with2OpenPlaces();
		String key = makeWorkflow(owner, workflow);
		((ObjectNode) workflow.at("/draft/nodes/createCI_1/request/body")).put("Name", "{#webhook.body.$.name}");

		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, workflow.toString());

		assertThat(change).as("the change").hasStatusOk();
		assertThat(warningsOf(change)).as("the warnings of the change").containsExactly(OPEN_SCRIPT);
		assertThat(warningsOf(WorkflowRequests.read(mvc, owner.sessionJwt(), key))).as("the warnings of a later read")
			.containsExactly(OPEN_SCRIPT);
	}

	@Test
	void changeNamesNoRepairedOpenPlaceWhenTheOwnerRepairsThemOneAfterTheOtherWithPatch() {
		LoggedInUser owner = aMember();
		String key = makeWorkflow(owner, with2OpenPlaces());

		MvcTestResult withoutTheScriptNode = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG, """
				[ { "op": "remove", "path": "/draft/nodes/script_1" }, { "op": "remove", "path": "/draft/order/0" } ]
				""");
		MvcTestResult withAnotherScript = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, SECOND_ETAG, """
				[ { "op": "replace", "path": "%s", "value": { "$oc_script": {
				    "inputs": { "text": "{#webhook.body.$.text}" }, "code": "return text.trim();" } } } ]
				""".formatted(NAME));

		assertThat(withoutTheScriptNode).as("the first repair").hasStatusOk();
		assertThat(warningsOf(withoutTheScriptNode)).as("the warnings of the first repair").containsExactly(OPEN_NAME);
		assertThat(withAnotherScript).as("the second repair").hasStatusOk();
		assertThat(warningsOf(withAnotherScript)).as("the warnings of the second repair").isEmpty();
		assertThat(warningsOf(WorkflowRequests.read(mvc, owner.sessionJwt(), key))).as("the warnings of a later read")
			.isEmpty();
	}

	@Test
	void eachResponseOfAWorkflowTemplateNamesEachOpenPlaceOfItsWorkflow() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, with2OpenPlaces());

		MvcTestResult make = makeTemplate(owner, workflow);
		String key = WorkflowTemplateRequests.keyOf(make);
		MvcTestResult read = WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), key);
		MvcTestResult change = WorkflowTemplateRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"description\": \"Each night.\" }");

		for (MvcTestResult response : List.of(read, change)) {
			assertThat(response).as("the response of the workflow template").hasStatusOk();
		}
		for (MvcTestResult response : List.of(make, read, change)) {
			assertThat(warningsOf(response)).as("the warnings of the make, the read, and then of the change")
				.containsExactlyInAnyOrder(OPEN_NAME, OPEN_SCRIPT);
		}
	}

	/// The content of a workflow template does not change, so only the workflow of its use has the repair.
	@Test
	void theUseNamesEachOpenPlaceAndARepairInItsWorkflowKeepsTheOnesOfTheWorkflowTemplate() {
		LoggedInUser owner = aMember();
		String template = WorkflowTemplateRequests.keyOf(makeTemplate(owner, makeWorkflow(owner, with2OpenPlaces())));

		MvcTestResult use = WorkflowTemplateRequests.use(mvc, owner.sessionJwt(), template,
				WorkflowTemplateRequests.useBody("Tickets Berlin", Map.of()).toString());
		MvcTestResult repair = WorkflowRequests.patch(mvc, owner.sessionJwt(), WorkflowRequests.keyOf(use), FIRST_ETAG,
				"[ { \"op\": \"replace\", \"path\": \"" + NAME + "\", \"value\": \"Server 1\" } ]");

		assertThat(warningsOf(use)).as("the warnings of the use").containsExactlyInAnyOrder(OPEN_NAME, OPEN_SCRIPT);
		assertThat(repair).as("the repair").hasStatusOk();
		assertThat(warningsOf(repair)).as("the warnings of the repaired workflow").containsExactly(OPEN_SCRIPT);
		assertThat(warningsOf(WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), template)))
			.as("the warnings of the workflow template")
			.containsExactlyInAnyOrder(OPEN_NAME, OPEN_SCRIPT);
	}

	/// The first node has a stop script, and only the last one has the typed value.
	@Test
	void readOfAWorkflowTemplateGivesPossibleCredentialBeforeTheOpenPlacesWhenANodeHasATypedCredential() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = with2OpenPlaces();
		((ObjectNode) workflow.at("/draft/nodes/createCI_1/request")).putObject("header")
			.put("X-Api-Key", "Typed-" + UUID.randomUUID());
		String key = WorkflowTemplateRequests.keyOf(makeTemplate(owner, makeWorkflow(owner, workflow)));

		MvcTestResult read = WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk();
		assertThat(warningsOf(read)).contains(OPEN_NAME, OPEN_SCRIPT)
			.extracting(warning -> warning.get("code"))
			.containsExactly("possible-credential", "stop-script", "stop-script");
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private String makeWorkflow(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	private MvcTestResult makeTemplate(LoggedInUser owner, String workflow) {
		return WorkflowTemplateRequests.make(mvc, owner.sessionJwt(),
				WorkflowTemplateRequests.body("Tickets to CMDB", workflow).toString());
	}

	private static List<Map<String, Object>> warningsOf(MvcTestResult response) {
		return JsonPath.read(LoginRequests.bodyOf(response), "$.warnings");
	}

	/// The script node stands before the node with the other stop script.
	private static ObjectNode with2OpenPlaces() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("script_1", StopScripts.asANode(StopScripts.lastLine("jump")));
		nodes.put("createCI_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/objects",
				  "request": { "body": { "Title": "New", "Name": %s } } }
				""".formatted(StopScripts.inAField("// {%#FFCFB5.(response).body.$.devices.device[0].name%}\n"
				+ StopScripts.lastLine("xml-response"))));
		return WorkflowFixture.withNodes(nodes);
	}

}
