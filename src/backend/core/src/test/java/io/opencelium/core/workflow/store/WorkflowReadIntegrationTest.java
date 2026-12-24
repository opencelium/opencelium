package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An OpenCelium user reads 1 workflow with {@code GET /api/workflows/{key}}. The owner and the tenant admin get the
 * status code 200, the revision number in the header {@code ETag}, and the read form: the workflow key, the workflow
 * name, the description, the username of the owner, the access level {@code admin}, the draft and the warnings. A
 * session JWT is sufficient for the owner, also without a role. The draft has the nodes, the order and the layout of
 * the save with each key and each value, also keys with a meaning for MongoDB, 100 levels and numbers with 34 digits.
 * A node that differs from the invoker of its connector stays as it is and gives no error and no warning. A reference
 * in a quoted text of an expression gives a warning at the make and at each read.
 * <p>
 * No workflow of the tests has an ACL entry. Each other OpenCelium user thus gets the status code 404 and
 * {@code workflow-not-found}, the same response as for a workflow key that no workflow has. A workflow of another tenant
 * does not exist, also for the tenant admin. The default admin of the setup has the role {@code ADMIN} and is the
 * tenant admin; the other OpenCelium users of the tests have the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkflowReadIntegrationTest {

	private static final String WORKFLOWS = "workflows";

	private static final String NOT_FOUND = "workflow-not-found";

	private static final String OTHER_TENANT = "tenant-a";

	/** A raw request with only its necessary fields. */
	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowReadIntegrationTest.class, () -> dataDir);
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
	void readGivesTheReadFormAndTheEtagWhenTheOwnerReadsAWorkflowWithEachNodeType() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String workflow = WorkflowFixture.withEachNodeType(connector).toString();
		String key = make(owner, workflow);

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		assertThat(WorkflowRequests.fieldsOf(read))
			.containsOnlyKeys("key", "name", "description", "owner", "access", "settings", "appliedSettings", "draft",
					"warnings")
			.containsEntry("key", key)
			.containsEntry("name", "Sync tickets to CMDB")
			.containsEntry("description", "Makes a CI for each open ticket.")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, owner))
			.containsEntry("access", "admin")
			.containsEntry("draft", WorkflowRequests.fieldsOf(workflow).get("draft"))
			.containsEntry("warnings", List.of());
	}

	/**
	 * The invoker has only the operation {@code getTicket}: <code>GET {url}/tickets</code> with the header
	 * {@code Authorization}. The first node names an operation that the invoker does not have. The second node names
	 * {@code getTicket}, but its method, its URL, its parameters, its header and its body are different.
	 */
	@Test
	void readGivesTheSameNodesOrderAndLayoutWithoutAWarningWhenTheNodesDifferFromTheInvoker() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("unknown_1", """
				{ "type": "operation", "name": "Close all", "connector": "KEY", "operation": "closeAllTickets",
				  "method": "DELETE", "url": "{url}/all-tickets" }
				""".replace("KEY", connector));
		nodes.put("getTicket_1", """
				{ "type": "operation", "connector": "KEY", "operation": "getTicket", "method": "PATCH",
				  "url": "{url}/v9/people/:id", "contentType": "application/vnd.desk+json",
				  "request": { "path": { "id": 7 }, "query": { "expand": true }, "header": { "X-Colour": "red" },
				    "body": { "age": "not a number", "tags": [ "a", null ] } } }
				""".replace("KEY", connector));
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);
		((ObjectNode) workflow.get("draft")).putObject("layout").putObject("unknown_1").put("x", 80).put("y", 120);
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString());
		String key = WorkflowRequests.keyOf(make);

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);

		Object draft = WorkflowRequests.fieldsOf(workflow.toString()).get("draft");
		assertThat(WorkflowRequests.fieldsOf(make)).as("the make").containsEntry("draft", draft)
			.containsEntry("warnings", List.of())
			.doesNotContainKey("errors");
		assertThat(read).hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read").containsEntry("draft", draft)
			.containsEntry("warnings", List.of())
			.doesNotContainKey("errors");
	}

	/** {@code $ref} with {@code $id} is a database reference of MongoDB, and {@code _class} names a class of core. */
	@Test
	void readGivesEachKeyAndEachNumberAgainWhenTheWorkflowHasKeysWithAMeaningForMongoDb() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "query": { "$filter": "open", "page.size": 10 }, "body": "FILL" } }
				""");
		((ObjectNode) workflow.get("draft")).putObject("layout").putObject("request_1").put("$x", 80)
			.put("_class", "java.util.Date");
		String body = workflow.toString().replace("\"FILL\"", """
				{ "a.b": 1, "$set": { "name": "x" }, "owner": { "$ref": "users", "$id": "5" },
				  "_class": "io.opencelium.core.user.store.UserDocument", "%": 3, "%$set": 4, "": 5, "price": 1.50,
				  "list": [ { "$set": 1, "_class": "java.util.Date" }, null, true, [] ] }
				""");
		String key = make(owner, body);

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read))
			.containsEntry("draft", WorkflowRequests.fieldsOf(body).get("draft"));
		assertThat(LoginRequests.bodyOf(read)).as("the text of the read").contains("1.50");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesAtALimitOfADraft")
	void readGivesTheSameDraftWhenItIsAtALimitOfADraft(String limit, String requestBody) {
		LoggedInUser owner = aMember();
		String workflow = WorkflowFixture.withRequestBody(requestBody);
		String key = make(owner, workflow);

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read))
			.containsEntry("draft", WorkflowRequests.fieldsOf(workflow).get("draft"));
	}

	/** The draft, the nodes, the node and its request are the levels 1 to 4, so 96 lists end at the level 100. */
	static Stream<Arguments> bodiesAtALimitOfADraft() {
		return Stream.of(arguments("100 levels", "[".repeat(96) + "]".repeat(96)),
				arguments("numbers with 34 digits", "[1234567890123456789012345678901234,"
						+ "-1234567890123456789012345678901234,1.234567890123456789012345678901234]"),
				arguments("the largest and the smallest exponent of the database", "[1E+6111,1E-6176]"));
	}

	@Test
	void readGivesTheWarningsOfTheMakeWhenALoopHoldsNoNode() {
		LoggedInUser owner = aMember();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("request_1", REQUEST);
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#request_1.rs.body.$.result[*]}\" }");
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNodes(nodes).toString());
		String key = WorkflowRequests.keyOf(make);

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath("$.warnings[*].code").asArray().containsExactly("block-empty");
		assertThat(WorkflowRequests.fieldsOf(read)).isEqualTo(WorkflowRequests.fieldsOf(make));
	}

	@Test
	void readGivesTheHeaderAsTypedAndTheWarningOfTheMakeWhenTheHeaderContentTypeHasAnotherFormatThanTheField() {
		LoggedInUser owner = aMember();
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "contentType": "application/json",
				  "request": { "header": { "content-type": "text/plain; charset=utf-8" }, "body": "a" } }
				""").toString());
		String key = WorkflowRequests.keyOf(make);

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson()
			.extractingPath("$.draft.nodes.request_1.request.header['content-type']")
			.isEqualTo("text/plain; charset=utf-8");
		assertThat(read).bodyJson()
			.extractingPath("$.warnings[*].code")
			.asArray()
			.containsExactly("content-type-mismatch");
		assertThat(WorkflowRequests.fieldsOf(read)).isEqualTo(WorkflowRequests.fieldsOf(make));
	}

	/** The node {@code request_2} is after the reader, so a reference outside the quoted text would be an error. */
	@Test
	void readGivesTheWarningOfTheMakeWhenAQuotedTextOfAnExpressionHoldsAReferenceToALaterNode() {
		LoggedInUser owner = aMember();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": { "note": { "$oc_expr": "'Ticket {#request_2.rs.body.$.id}'" } } } }
				""");
		nodes.put("request_2", REQUEST);
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNodes(nodes).toString());
		String key = WorkflowRequests.keyOf(make);

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson()
			.extractingPath("$.warnings")
			.asArray()
			.singleElement(InstanceOfAssertFactories.map(String.class, Object.class))
			.containsOnlyKeys("alias", "path", "code", "message")
			.containsEntry("alias", "request_1")
			.containsEntry("path", "/draft/nodes/request_1/request/body/note/$oc_expr")
			.containsEntry("code", "reference-in-quoted-text")
			.hasEntrySatisfying("message",
					message -> assertThat((String) message).isNotBlank().doesNotContain("request_2"));
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read form").isEqualTo(WorkflowRequests.fieldsOf(make));
	}

	/**
	 * The test compares the read of the workflow of another owner with a read of the same workflow key after the
	 * workflow is gone, so that the 2 responses can be equal in each byte.
	 */
	@Test
	void readGivesTheResponseOfAnUnknownKeyWhenTheWorkflowBelongsToAnotherOwner() {
		String key = make(aMember(), WorkflowFixture.withNode("request_1", REQUEST).toString());
		LoggedInUser other = aMember();

		MvcTestResult readOfAnother = WorkflowRequests.read(mvc, other.sessionJwt(), key);

		long removed = mongo.getCollection(WORKFLOWS).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed workflow").isEqualTo(1L);
		MvcTestResult readOfUnknown = WorkflowRequests.read(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(readOfUnknown, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(readOfAnother).as("the read of the workflow of another owner").hasStatus(HttpStatus.NOT_FOUND);
		assertThat(readOfAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(readOfUnknown.getResponse().getContentType());
		assertThat(readOfAnother.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").isEmpty();
		assertThat(LoginRequests.bodyOf(readOfAnother)).as("the body").isEqualTo(LoginRequests.bodyOf(readOfUnknown));
	}

	@Test
	void readGivesTheReadFormWithTheUsernameOfTheOwnerWhenTheTenantAdminReadsAWorkflowOfAnotherOwner() {
		LoggedInUser owner = aMember();
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNode("request_1", REQUEST).toString());
		String key = WorkflowRequests.keyOf(make);

		MvcTestResult read = WorkflowRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);

		assertThat(read).as("the read of the tenant admin").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		assertThat(WorkflowRequests.fieldsOf(read)).containsEntry("owner", LoginRequests.usernameOf(mongo, owner))
			.isEqualTo(WorkflowRequests.fieldsOf(make));
	}

	/** Only a sender with a role makes a workflow, so the test gives a stored workflow to a user without a role. */
	@Test
	void readGivesTheWorkflowWhenTheOwnerHasNoRole() {
		String key = make(aMember(), WorkflowFixture.withNode("request_1", REQUEST).toString());
		LoggedInUser withoutARole = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);
		setInTheStoredWorkflow(key, "owner", withoutARole.userId());

		MvcTestResult read = WorkflowRequests.read(mvc, withoutARole.sessionJwt(), key);

		assertThat(read).hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).containsEntry("key", key)
			.containsEntry("owner", LoginRequests.usernameOf(mongo, withoutARole));
	}

	/**
	 * In the self-host mode no request runs for another tenant, so the test moves the stored workflow to another tenant
	 * of the same database.
	 */
	@Test
	void readGivesWorkflowNotFoundToTheOwnerAndTheTenantAdminWhenTheWorkflowBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		String key = make(owner, WorkflowFixture.withNode("request_1", REQUEST).toString());
		setInTheStoredWorkflow(key, "tenantId", OTHER_TENANT);

		MvcTestResult readOfTheOwner = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		MvcTestResult readOfTheAdmin = WorkflowRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);

		LoginRequests.assertProblem(readOfTheOwner, HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(readOfTheAdmin, HttpStatus.NOT_FOUND, NOT_FOUND);
	}

	/**
	 * A text in place of the list {@code order} makes the stored workflow unreadable. The text of the exception of Spring
	 * Data then holds the nodes, so neither the response nor the log can show that text.
	 */
	@Test
	void readGivesStatus500WithoutAValueInTheResponseAndInTheLogWhenTheStoredWorkflowIsDamaged(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		String key = make(owner, WorkflowFixture.withRequestBody("{ \"text\": \"" + marker + "\" }"));
		setInTheStoredWorkflow(key, "order", "no list");

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);

		LoginRequests.assertProblem(read, HttpStatus.INTERNAL_SERVER_ERROR, "read-failed");
		assertThat(read).bodyText().doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(LoggedInUser owner, String workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private void setInTheStoredWorkflow(String key, String field, String value) {
		long changed = mongo.getCollection(WORKFLOWS)
			.updateOne(new Document("_id", key), new Document("$set", new Document(field, value)))
			.getModifiedCount();
		assertThat(changed).as("the stored workflows with the new value of " + field).isEqualTo(1L);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
