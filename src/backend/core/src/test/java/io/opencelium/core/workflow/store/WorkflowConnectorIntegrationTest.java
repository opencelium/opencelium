package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.assertj.core.groups.Tuple;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The connector of a node of a workflow. A make needs the access level {@code execute} of the sender on the connector
 * of each connector operation, and no access level on its invoker. An unknown connector key, a connector without an
 * access level and a connector with only {@code view} give the same response: the status code 400,
 * {@code invalid-workflow} and the error {@code connector-not-usable} at the field {@code connector} of the node. Core
 * keeps nothing. The check endpoint gives the same errors with the status code 200. A clear-text credential is an error
 * in the same response, and neither the response nor the log shows a value of a node.
 * <p>
 * A read keeps the connector key and gives a warning with the same code for each such node, for the OpenCelium user who
 * reads and at the time of the read. The tenant admin can use each connector of the tenant, so the read of the tenant
 * admin has only the warnings of the connectors that do not exist any more.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkflowConnectorIntegrationTest {

	private static final String WORKFLOWS = "workflows";

	private static final String NOT_USABLE = "connector-not-usable";

	private static final String CLEAR_TEXT = "clear-text-credential";

	private static final String UNKNOWN_KEY = "no-such-connector";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowConnectorIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** The first node has a connector of the sender, so only the second node has an error. */
	@Test
	void makeGivesStatus400WithTheErrorOfTheNodeAndKeepsNothingWhenAConnectorIsUnknown() {
		LoggedInUser sender = aMember();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation(ConnectorRequests.makeWithANewInvoker(mvc, sender)));
		nodes.put("createCI_1", operation(UNKNOWN_KEY));
		String workflow = WorkflowFixture.withNodes(nodes).toString();

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(errorsOf(make)).singleElement().satisfies(error -> {
			assertThat(error).containsOnlyKeys("alias", "path", "code", "message")
				.containsEntry("alias", "createCI_1")
				.containsEntry("path", "/draft/nodes/createCI_1/connector")
				.containsEntry("code", NOT_USABLE);
			assertThat((String) error.get("message")).isNotBlank().doesNotContain(UNKNOWN_KEY);
		});
		assertThat(warningsOf(make)).isEmpty();
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	/**
	 * The connector of the owner has no ACL entry for the sender, or an ACL entry {@code view}. The response is the
	 * response for an unknown connector key in each byte, so it does not show that the connector exists.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "none", "view" })
	void makeAndCheckGiveTheResponseOfAnUnknownConnectorWhenTheAccessLevelIsBelowExecute(String level) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		share(owner, connector, sender, level);
		String workflow = workflowWith(connector);

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);
		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(findings(errorsOf(make))).containsExactly(notUsable("getTickets_1"));
		assertThat(check).as("the check").hasStatusOk();
		assertThat(findings(errorsOf(check))).as("the errors of the check").containsExactly(notUsable("getTickets_1"));
		assertThat(LoginRequests.bodyOf(make)).as("the body of the make").isEqualTo(LoginRequests
			.bodyOf(WorkflowRequests.make(mvc, sender.sessionJwt(), workflowWith(UNKNOWN_KEY))));
		assertThat(LoginRequests.bodyOf(check)).as("the body of the check").isEqualTo(LoginRequests
			.bodyOf(WorkflowRequests.check(mvc, sender.sessionJwt(), workflowWith(UNKNOWN_KEY))));
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	/** The sender has no access level on the invoker of the connector. */
	@Test
	void makeGivesCreatedWithoutAWarningWhenTheAccessLevelOfTheSenderBecomesExecute() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String invoker = JsonPath.read(LoginRequests.bodyOf(ConnectorRequests.read(mvc, owner.sessionJwt(), connector)),
				"$.invoker");
		assertThat(InvokerRequests.read(mvc, sender.sessionJwt(), invoker)).as("the read of the invoker")
			.hasStatus(HttpStatus.NOT_FOUND);
		String workflow = workflowWith(connector);

		share(owner, connector, sender, "view");
		MvcTestResult makeWithView = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);
		share(owner, connector, sender, "execute");
		MvcTestResult makeWithExecute = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);

		assertThat(makeWithView).as("the make with view").hasStatus(HttpStatus.BAD_REQUEST);
		WorkflowRequests.keyOf(makeWithExecute);
		assertThat(warningsOf(makeWithExecute)).as("the warnings with execute").isEmpty();
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isEqualTo(1);
	}

	/**
	 * The connector of the first node is a number, so core cannot look for it and names only its type. The second node
	 * has 3 errors: its connector, its username in the URL and its header.
	 */
	@Test
	void makeAndCheckGiveEachErrorInOneResponseWhenNodesHaveCredentialsAndConnectorsThatAreNotUsable() {
		LoggedInUser sender = aMember();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation(UNKNOWN_KEY).replace("\"" + UNKNOWN_KEY + "\"", "5"));
		nodes.put("createCI_1", """
				{ "type": "operation", "connector": "KEY", "method": "POST", "url": "https://bob@api.example.com/objects",
				  "request": { "header": { "Authorization": "Bearer abc" } } }
				""".replace("KEY", UNKNOWN_KEY));
		String workflow = WorkflowFixture.withNodes(nodes).toString();

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);
		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(findings(errorsOf(make))).containsExactlyInAnyOrder(
				tuple("getTickets_1", "/draft/nodes/getTickets_1/connector", "wrong-type"),
				tuple("createCI_1", "/draft/nodes/createCI_1/url", CLEAR_TEXT),
				tuple("createCI_1", "/draft/nodes/createCI_1/request/header/Authorization", CLEAR_TEXT),
				notUsable("createCI_1"));
		assertThat(check).as("the check").hasStatusOk();
		assertThat(errorsOf(check)).as("the errors of the check").isEqualTo(errorsOf(make));
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	/** A placeholder in place of the credential passes, so a person repairs the node with it. */
	@Test
	void makeGivesCreatedWhenAPlaceholderReplacesTheClearTextCredentialOfAnOperation() {
		LoggedInUser sender = aMember();
		String node = """
				{ "type": "operation", "connector": "KEY", "method": "GET", "url": "{url}/tickets",
				  "request": { "header": { "Authorization": "VALUE" } } }
				""".replace("KEY", ConnectorRequests.makeWithANewInvoker(mvc, sender));

		MvcTestResult refused = WorkflowRequests.make(mvc, sender.sessionJwt(),
				WorkflowFixture.withNode("getTickets_1", node.replace("VALUE", "Bearer abc")).toString());
		MvcTestResult kept = WorkflowRequests.make(mvc, sender.sessionJwt(),
				WorkflowFixture.withNode("getTickets_1", node.replace("VALUE", "{token}")).toString());

		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(findings(errorsOf(refused))).containsExactly(
				tuple("getTickets_1", "/draft/nodes/getTickets_1/request/header/Authorization", CLEAR_TEXT));
		WorkflowRequests.keyOf(kept);
	}

	/** The marker is the connector key, the username in the URL and the credential in a header. */
	@Test
	void makeAndCheckShowNoValueInTheResponseAndInTheLogWhenANodeHasACredentialAndAnUnknownConnector(
			CapturedOutput output) {
		LoggedInUser sender = aMember();
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		String workflow = WorkflowFixture.withNode("getTickets_1", """
				{ "type": "operation", "connector": "MARKER", "method": "GET", "url": "https://MARKER@api.example.com",
				  "request": { "header": { "Authorization": "Bearer MARKER" } } }
				""".replace("MARKER", marker)).toString();

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);
		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(errorsOf(make)).hasSize(3);
		assertThat(errorsOf(check)).hasSize(3);
		assertThat(make).bodyText().doesNotContain(marker);
		assertThat(check).bodyText().doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/** The sender loses the access level after the make, and gets it again after the first read. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "none", "view" })
	void readGivesAWarningAndTheSameDraftOnlyWhileTheAccessLevelOfTheReaderIsBelowExecute(String level) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		share(owner, connector, reader, "execute");
		String workflow = workflowWith(connector);
		String key = make(reader, workflow);

		share(owner, connector, reader, level);
		MvcTestResult read = WorkflowRequests.read(mvc, reader.sessionJwt(), key);
		share(owner, connector, reader, "execute");
		MvcTestResult readWithExecute = WorkflowRequests.read(mvc, reader.sessionJwt(), key);

		assertThat(read).as("the read below execute").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		assertThat(WorkflowRequests.fieldsOf(read))
			.containsOnlyKeys("key", "name", "description", "owner", "access", "settings", "appliedSettings", "draft",
					"warnings")
			.containsEntry("access", "admin")
			.containsEntry("draft", WorkflowRequests.fieldsOf(workflow).get("draft"));
		assertThat(warningsOf(read)).singleElement().satisfies(warning -> {
			assertThat(warning).containsOnlyKeys("alias", "path", "code", "message")
				.containsEntry("alias", "getTickets_1")
				.containsEntry("path", "/draft/nodes/getTickets_1/connector")
				.containsEntry("code", NOT_USABLE);
			assertThat((String) warning.get("message")).isNotBlank().doesNotContain(connector);
		});
		assertThat(readWithExecute).as("the read with execute").hasStatusOk();
		assertThat(warningsOf(readWithExecute)).as("the warnings with execute").isEmpty();
	}

	/** The connector of the first node belongs to another OpenCelium user, and the second one is deleted. */
	@Test
	void readGivesTheWarningsOfTheReaderWhenTheOwnerAndTheTenantAdminReadTheSameWorkflow() {
		LoggedInUser connectorOwner = aMember();
		LoggedInUser owner = aMember();
		String shared = ConnectorRequests.makeWithANewInvoker(mvc, connectorOwner);
		String own = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		share(connectorOwner, shared, owner, "execute");
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation(shared));
		nodes.put("createCI_1", operation(own));
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#getTickets_1.rs.body.$.result[*]}\" }");
		String key = make(owner, WorkflowFixture.withNodes(nodes).toString());
		share(connectorOwner, shared, owner, "none");
		assertThat(ConnectorRequests.delete(mvc, owner.sessionJwt(), own)).as("the delete of the connector")
			.hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult readOfTheOwner = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		MvcTestResult readOfTheAdmin = WorkflowRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);

		Tuple emptyLoop = tuple("loop_1", "/draft/order/2", "block-empty");
		assertThat(readOfTheOwner).as("the read of the owner").hasStatusOk();
		assertThat(findings(warningsOf(readOfTheOwner))).as("the warnings of the owner")
			.containsExactlyInAnyOrder(notUsable("getTickets_1"), notUsable("createCI_1"), emptyLoop);
		assertThat(readOfTheAdmin).as("the read of the tenant admin").hasStatusOk();
		assertThat(findings(warningsOf(readOfTheAdmin))).as("the warnings of the tenant admin")
			.containsExactlyInAnyOrder(notUsable("createCI_1"), emptyLoop);
	}

	@Test
	void checkGives100ErrorsAndReadGives100WarningsWhen101NodesHaveAConnectorThatIsNotUsable() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		share(owner, connector, sender, "execute");
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int i = 0; i < 101; i++) {
			nodes.put("getTickets_" + i, operation(connector));
		}
		String workflow = WorkflowFixture.withNodes(nodes).toString();
		String key = make(sender, workflow);
		share(owner, connector, sender, "none");

		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow);
		MvcTestResult read = WorkflowRequests.read(mvc, sender.sessionJwt(), key);

		assertThat(check).as("the check").hasStatusOk();
		assertThat(errorsOf(check)).as("the errors of the check").hasSize(100)
			.allSatisfy(error -> assertThat(error).containsEntry("code", NOT_USABLE));
		assertThat(read).as("the read").hasStatusOk();
		assertThat(warningsOf(read)).as("the warnings of the read").hasSize(100)
			.allSatisfy(warning -> assertThat(warning).containsEntry("code", NOT_USABLE));
	}

	/** A correct workflow with 1 node, the connector operation {@code getTickets_1}. */
	private static String workflowWith(String connector) {
		return WorkflowFixture.withNode("getTickets_1", operation(connector)).toString();
	}

	/** A connector operation without a rule to break other than the rule of its connector. */
	private static String operation(String connector) {
		return """
				{ "type": "operation", "connector": "KEY", "operation": "getTicket", "method": "GET",
				  "url": "{url}/tickets", "request": { "header": { "Authorization": "{authorization}" } } }
				""".replace("KEY", connector);
	}

	/** The error or the warning of the connector of the node with the alias. */
	private static Tuple notUsable(String alias) {
		return tuple(alias, "/draft/nodes/" + alias + "/connector", NOT_USABLE);
	}

	/** Makes the workflow of the sender, which core must keep, and gives its key. */
	private String make(LoggedInUser sender, String workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sender.sessionJwt(), workflow));
	}

	/** @param level the new access level of the user on the connector; {@code none} removes the ACL entry */
	private void share(LoggedInUser owner, String connector, LoggedInUser user, String level) {
		assertThat(ConnectorRequests.share(mvc, owner.sessionJwt(), connector,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level)))
			.as("the share with the access level %s", level).hasStatusOk();
	}

	private static List<Map<String, Object>> errorsOf(MvcTestResult response) {
		assertThat(response).bodyJson().extractingPath("$.errors").asArray();
		return JsonPath.read(LoginRequests.bodyOf(response), "$.errors");
	}

	private static List<Map<String, Object>> warningsOf(MvcTestResult response) {
		assertThat(response).bodyJson().extractingPath("$.warnings").asArray();
		return JsonPath.read(LoginRequests.bodyOf(response), "$.warnings");
	}

	/** Each error or each warning without its message: the alias, the JSON Pointer and the code. */
	private static List<Tuple> findings(List<Map<String, Object>> findings) {
		return findings.stream().map(finding -> tuple(finding.get("alias"), finding.get("path"), finding.get("code")))
			.toList();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private long workflowsOf(LoggedInUser owner) {
		return mongo.getCollection(WORKFLOWS).countDocuments(new Document("owner", owner.userId()));
	}

}
