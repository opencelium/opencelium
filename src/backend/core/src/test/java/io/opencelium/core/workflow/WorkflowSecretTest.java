package io.opencelium.core.workflow;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.assertj.core.groups.Tuple;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * A secret global variable in the nodes of a workflow. Core keeps a workflow with the secret in a header of a raw
 * request when the address of the node is an address of the secret. Core refuses another address
 * ({@code secret-address-refused}), another place ({@code secret-not-in-header}), and a reference that reads the headers
 * of that node ({@code secret-read-by-reference}). The check endpoint gives the same errors with the status code 200.
 * <p>
 * An error of the address and of the place is only a warning at a node without a change. A sender without {@code execute}
 * still gets the error of a reference to the headers of a stored node, because that header holds the secret.
 * <p>
 * Core keeps a workflow with a credential header that names a global variable that is not secret, and gives the warning
 * {@code credential-not-secret}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowSecretTest {

	private static final String AUTHORIZATION = "/draft/nodes/sendMessage_1/request/header/Authorization";

	/** The address of the node, which core refuses for the secret. */
	private static final Tuple ADDRESS_REFUSED = tuple("sendMessage_1", AUTHORIZATION, "secret-address-refused");

	private static final Tuple NOT_USABLE = tuple("sendMessage_1", AUTHORIZATION, "global-variable-not-usable");

	private static final Tuple READ_BY_REFERENCE = tuple("sendReport_1", "/draft/nodes/sendReport_1/request/body",
			"secret-read-by-reference");

	/** The header {@code ETag} of a new workflow and of a new global variable. */
	private static final String FIRST_ETAG = "\"1\"";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowSecretTest.class, () -> dataDir);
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
	void makeAndCheckKeepTheWorkflowWithoutAWarningWhenAHeaderNamesASecretForTheAddressOfTheNode() {
		LoggedInUser owner = aMember();
		String secret = randomText();
		ObjectNode workflow = workflowWith(makeSecret(owner, secret, "https://chat.example.com").name());

		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString());
		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), workflow.toString());

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), WorkflowRequests.keyOf(make));
		assertThat(findingsOf(make, "warnings")).as("the warnings of the make").isEmpty();
		assertThat(check).as("the check").hasStatusOk();
		assertThat(findingsOf(check, "errors")).as("the errors of the check").isEmpty();
		assertThat(findingsOf(check, "warnings")).as("the warnings of the check").isEmpty();
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read")
			.containsEntry("draft", WorkflowRequests.fieldsOf(workflow.toString()).get("draft"))
			.containsEntry("warnings", List.of());
		assertThat(read).as("the read").bodyText().doesNotContain(secret);
	}

	@Test
	void changeGivesAnErrorAndKeepsTheStoredWorkflowWhenTheSecretGetsAnotherAddressOrMovesIntoTheBody() {
		LoggedInUser owner = aMember();
		String name = makeSecret(owner, randomText(), "https://chat.example.com").name();
		ObjectNode workflow = workflowWith(name);
		String key = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
		ObjectNode otherAddress = workflow.deepCopy();
		((ObjectNode) otherAddress.at("/draft/nodes/sendMessage_1")).put("url", "https://api.example.com/messages");
		ObjectNode inTheBody = workflow.deepCopy();
		WorkflowFixture.setRequestBody(inTheBody, "sendMessage_1", "{ \"token\": \"{#global." + name + "}\" }");

		MvcTestResult addressChange = change(owner, key, otherAddress);
		MvcTestResult bodyChange = change(owner, key, inTheBody);

		assertRefused(addressChange, ADDRESS_REFUSED);
		assertRefused(bodyChange,
				tuple("sendMessage_1", "/draft/nodes/sendMessage_1/request/body/token", "secret-not-in-header"));
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly(FIRST_ETAG);
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read").containsEntry("draft",
				WorkflowRequests.fieldsOf(workflow.toString()).get("draft"));
	}

	@Test
	void makeAndCheckGiveAnErrorAndKeepNothingWhenALaterNodeReadsTheHeaderWithTheSecret() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = withAReader(
				workflowWith(makeSecret(owner, randomText(), "https://chat.example.com").name()));

		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString());
		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), workflow.toString());

		assertRefused(make, READ_BY_REFERENCE);
		assertThat(check).as("the check").hasStatusOk();
		assertThat(findingsOf(check, "errors")).as("the errors of the check").containsExactly(READ_BY_REFERENCE);
		assertThat(mongo.getCollection(StoredWorkflows.COLLECTION)
			.countDocuments(new Document("owner", owner.userId()))).as("the workflows of the owner").isZero();
	}

	/**
	 * The sender loses the access level after the make. The second change also gives the node with the secret a new URL,
	 * so its header is not the stored one, and the response does not show that the name is secret.
	 */
	@Test
	void changeGivesTheErrorOfTheReadOnlyForTheStoredHeaderWhenTheSenderLosesExecute() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		Made secret = makeSecret(owner, randomText(), "https://chat.example.com");
		share(owner, secret, sender, "execute");
		ObjectNode workflow = workflowWith(secret.name());
		String key = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, sender.sessionJwt(), workflow.toString()));
		share(owner, secret, sender, "none");
		ObjectNode withAReader = withAReader(workflow.deepCopy());
		ObjectNode withAChangedNode = withAReader.deepCopy();
		((ObjectNode) withAChangedNode.at("/draft/nodes/sendMessage_1")).put("url", "https://chat.example.com/reports");

		MvcTestResult readOfTheStoredHeader = change(sender, key, withAReader);
		MvcTestResult readOfTheChangedNode = change(sender, key, withAChangedNode);

		assertRefused(readOfTheStoredHeader, READ_BY_REFERENCE);
		assertThat(findingsOf(readOfTheStoredHeader, "warnings")).as("the warnings of the first change")
			.containsExactly(NOT_USABLE);
		assertRefused(readOfTheChangedNode, NOT_USABLE);
		assertThat(findingsOf(readOfTheChangedNode, "warnings")).as("the warnings of the second change").isEmpty();
	}

	/** The secret global variable has 2 addresses, and its change removes the address of the node. */
	@Test
	void readAndChangeGiveAWarningAtTheStoredNodeWhenTheSecretLosesTheAddressOfTheNode() {
		LoggedInUser owner = aMember();
		Made secret = makeSecret(owner, randomText(), "https://chat.example.com", "https://mail.example.com");
		ObjectNode workflow = workflowWith(secret.name());
		String key = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
		assertThat(GlobalVariableRequests.change(mvc, owner.sessionJwt(), secret.key(), FIRST_ETAG,
				"{ \"addresses\": [ \"https://mail.example.com\" ] }"))
			.as("the change of the addresses").hasStatusOk();
		ObjectNode changedNode = workflow.deepCopy();
		((ObjectNode) changedNode.at("/draft/nodes/sendMessage_1")).put("method", "PUT");

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		MvcTestResult refused = change(owner, key, changedNode);
		MvcTestResult kept = change(owner, key, workflow.deepCopy().put("description", "Sends each ticket."));

		assertThat(read).as("the read").hasStatusOk();
		assertThat(findingsOf(read, "warnings")).as("the warnings of the read").containsExactly(ADDRESS_REFUSED);
		assertRefused(refused, ADDRESS_REFUSED);
		assertThat(kept).as("the change without a changed node").hasStatusOk();
		assertThat(findingsOf(kept, "warnings")).as("the warnings of the change").containsExactly(ADDRESS_REFUSED);
	}

	@Test
	void makeCheckAndReadGiveAWarningWhenACredentialHeaderNamesAGlobalVariableThatIsNotSecret() {
		LoggedInUser owner = aMember();
		String name = GlobalVariableRequests.aName();
		GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"Support\"").toString()));
		String workflow = workflowWith(name).toString();
		Tuple warning = tuple("sendMessage_1", AUTHORIZATION, "credential-not-secret");

		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), workflow);
		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), workflow);
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), WorkflowRequests.keyOf(make));

		assertThat(findingsOf(make, "warnings")).as("the warnings of the make").containsExactly(warning);
		assertThat(findingsOf(check, "errors")).as("the errors of the check").isEmpty();
		assertThat(findingsOf(check, "warnings")).as("the warnings of the check").containsExactly(warning);
		assertThat(findingsOf(read, "warnings")).as("the warnings of the read").containsExactly(warning);
	}

	/** A workflow with the raw request {@code sendMessage_1}, whose header {@code Authorization} names the variable. */
	private static ObjectNode workflowWith(String name) {
		return WorkflowFixture.withNode("sendMessage_1", """
				{ "type": "request", "method": "POST", "url": "https://chat.example.com/messages",
				  "request": { "header": { "Authorization": "Bearer {#global.NAME}" } } }
				""".replace("NAME", name));
	}

	/** Adds the raw request {@code sendReport_1} after the other node. Its body reads the header of that node. */
	private static ObjectNode withAReader(ObjectNode workflow) {
		ObjectNode reader = WorkflowFixture.withNode("sendReport_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/reports",
				  "request": { "body": "{#sendMessage_1.rq.header.$.Authorization}" } }
				""");
		((ObjectNode) workflow.at("/draft/nodes")).set("sendReport_1", reader.at("/draft/nodes/sendReport_1"));
		workflow.withArray("/draft/order").add(reader.at("/draft/order/0"));
		return workflow;
	}

	/** A change of the workflow that has the revision number of its make. */
	private MvcTestResult change(LoggedInUser sender, String key, ObjectNode workflow) {
		return WorkflowRequests.change(mvc, sender.sessionJwt(), key, FIRST_ETAG, workflow.toString());
	}

	private static void assertRefused(MvcTestResult response, Tuple error) {
		LoginRequests.assertProblem(response, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(findingsOf(response, "errors")).as("the errors").containsExactly(error);
	}

	/**
	 * @param field {@code errors} or {@code warnings}
	 * @return the alias, the JSON Pointer and the code of each entry of the field
	 */
	private static List<Tuple> findingsOf(MvcTestResult response, String field) {
		assertThat(response).bodyJson().extractingPath("$." + field).asArray();
		List<Map<String, Object>> findings = JsonPath.read(LoginRequests.bodyOf(response), "$." + field);
		return findings.stream()
			.map(finding -> tuple(finding.get("alias"), finding.get("path"), finding.get("code")))
			.toList();
	}

	private Made makeSecret(LoggedInUser owner, String value, String... addresses) {
		String name = GlobalVariableRequests.aName();
		return new Made(name, GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.secretBody(name, value, addresses).toString())));
	}

	/** @param level the new access level of the user on the global variable; {@code none} removes the ACL entry */
	private void share(LoggedInUser owner, Made variable, LoggedInUser user, String level) {
		assertThat(GlobalVariableRequests.share(mvc, owner.sessionJwt(), variable.key(),
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level)))
			.as("the share with the access level %s", level).hasStatusOk();
	}

	/** A text that no other text of a test holds. */
	private static String randomText() {
		return UUID.randomUUID().toString();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** A global variable of a make: the name in a reference, and the key in the path of an endpoint. */
	private record Made(String name, String key) {

	}

}
