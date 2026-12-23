package io.opencelium.core.workflow.edit;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import com.mongodb.client.result.DeleteResult;
import org.assertj.core.groups.Tuple;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.StoredGlobalVariables.everyoneEntry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The owner or the tenant admin replaces a workflow with {@code PUT /api/workflows/{key}}, the body of a make, and the
 * header {@code If-Match} with the revision number of a read. The response has the status code 200, the next revision
 * number in the header {@code ETag}, and the read form. Core ignores the fields {@code key}, {@code owner} and
 * {@code warnings} of the body. Core keeps the full change or nothing. The status codes come in this order:
 * <ol>
 * <li>404 and {@code workflow-not-found} for a workflow key that no workflow has, and the same response for a workflow
 * without access for the sender.</li>
 * <li>428 and {@code revision-required} without {@code If-Match} or with {@code *}, and 412 and
 * {@code revision-mismatch} for a header that is not the strong entity tag of the stored revision number.</li>
 * <li>415 for another media type than JSON, 413 for a body larger than 5 MB, where 1 MB is 1,048,576 bytes, and 400 and
 * {@code invalid-workflow-body} for a body that is not 1 JSON object or repeats a key.</li>
 * <li>400 and {@code invalid-workflow} for a workflow with an error.</li>
 * <li>409 and {@code workflow-name-in-use} for the name of another workflow of the owner, not case-sensitive.</li>
 * </ol>
 * Core compares the nodes with the stored workflow. A new or changed node with a connector that the sender cannot use is
 * an error, and the same node without a change is a warning. The check endpoint makes the same comparison when its body
 * has the workflow key in the field {@code key}, and a workflow key without access gets 404 there too. In that field,
 * {@code null} is no key, and each other value that is not the key of a workflow gets 404.
 * <p>
 * No log line holds a value of a node. The OpenCelium users of the tests have the role {@code MEMBER}. The exceptions
 * are the tenant admins, which are the default admin of the setup and new OpenCelium users with the role {@code ADMIN},
 * and 1 session JWT without a role.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkflowChangeIntegrationTest {

	/** The largest body: 5 MB. */
	private static final int LIMIT_BYTES = 5_242_880;

	/** The header {@code ETag} of a new workflow. */
	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String NOT_FOUND = "workflow-not-found";

	private static final String NAME_IN_USE = "workflow-name-in-use";

	private static final String INVALID_WORKFLOW = "invalid-workflow";

	private static final String REVISION_REQUIRED = "revision-required";

	private static final String REVISION_MISMATCH = "revision-mismatch";

	/** A key in the form of a workflow key that no workflow has. */
	private static final String UNKNOWN_KEY = "AAAAAAAAAAAAAAAAAAAAAA";

	/** A raw request with only its necessary fields. */
	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowChangeIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	TokenSignature signature;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	/** The configured level of each log that a test changed; {@code null} for a log without a level of its own. */
	private final Map<String, LogLevel> levelsBefore = new LinkedHashMap<>();

	/** A log level belongs to the JVM, so it must not stay for the next test. */
	@AfterEach
	void logAsBefore() {
		levelsBefore.forEach(logging::setLogLevel);
	}

	/** The stored workflow has other nodes, a description and a layout, and the body has no description and no layout. */
	@Test
	void changeReplacesTheFullWorkflowAndGivesTheReadFormWithTheNextEtagWhenTheOwnerSendsAnotherWorkflow() {
		LoggedInUser owner = aMember();
		String key = make(owner, WorkflowFixture.withEachNodeType(ConnectorRequests.makeWithANewInvoker(mvc, owner)));
		StoredWorkflows.setField(mongo, key, "acl", List.of(everyoneEntry("view")));
		ObjectNode workflow = WorkflowFixture.withEachBlock().put("name", "Sync orders");

		MvcTestResult change = change(owner, key, FIRST_ETAG, workflow);

		assertThat(change).as("the change").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(etagsOf(change)).as("the header ETag").containsExactly(SECOND_ETAG);
		assertThat(WorkflowRequests.fieldsOf(change))
			.containsOnlyKeys("key", "name", "description", "owner", "draft", "warnings")
			.containsEntry("key", key)
			.containsEntry("name", "Sync orders")
			.containsEntry("description", null)
			.containsEntry("owner", LoginRequests.usernameOf(mongo, owner))
			.containsEntry("draft", draftOf(workflow.toString()))
			.containsEntry("warnings", List.of());
		assertRead(owner, key, SECOND_ETAG, WorkflowRequests.fieldsOf(change));
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow")
			.containsEntry("owner", owner.userId())
			.containsEntry("tenantId", TenantId.SELF_HOST.value())
			.containsEntry("acl", List.of(everyoneEntry("view")));
	}

	/**
	 * No node has the alias {@code request_2}, so core removes its layout. The keys have a meaning for MongoDB, and the
	 * text at each key {@code _id} has the form of an ID that MongoDB makes.
	 */
	@Test
	void changeKeepsTheDescriptionTheLayoutAndEachKeyAndNumberWhenTheNewDraftHasKeysWithAMeaningForMongoDb() {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		ObjectNode workflow = WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "query": { "$filter": "open", "page.size": 10 }, "body": "FILL" } }
				""").put("description", "Sends the open tickets.");
		ObjectNode layout = ((ObjectNode) workflow.get("draft")).putObject("layout");
		layout.putObject("request_1")
			.put("$x", 80)
			.put("_class", "java.util.Date")
			.put("_id", "507f1f77bcf86cd799439011");
		String kept = withTheReservedKeys(workflow);
		layout.putObject("request_2").put("x", 160);

		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				withTheReservedKeys(workflow));

		assertThat(change).as("the change").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(change)).containsEntry("description", "Sends the open tickets.")
			.containsEntry("draft", draftOf(kept));
		assertRead(owner, key, SECOND_ETAG, WorkflowRequests.fieldsOf(change));
	}

	/** The body is the read form with a new name. The owner can use the connector of each connector operation. */
	@Test
	void changeGivesNoWarningAndKeepsTheDraftWhenTheOwnerSendsTheReadFormWithANewName() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = WorkflowFixture.withEachNodeType(ConnectorRequests.makeWithANewInvoker(mvc, owner));
		String key = make(owner, workflow);
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read).as("the read before the change").hasStatusOk();

		MvcTestResult change = change(owner, key, FIRST_ETAG,
				InvokerChanges.jsonOf(LoginRequests.bodyOf(read)).put("name", "Sync orders"));

		assertThat(change).as("the change").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(change)).containsEntry("name", "Sync orders")
			.containsEntry("draft", draftOf(workflow.toString()))
			.containsEntry("warnings", List.of());
		assertRead(owner, key, SECOND_ETAG, WorkflowRequests.fieldsOf(change));
	}

	/** The body names the key and the owner of another workflow, and a warning that the new workflow does not have. */
	@Test
	void changeIgnoresTheKeyTheOwnerAndTheWarningsWhenTheBodyHasThoseOfAnotherWorkflow() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String key = make(owner, named("Sync tickets"));
		String keyOfTheOther = make(other, named("Close tickets"));
		Document otherBefore = StoredWorkflows.workflow(mongo, keyOfTheOther);
		ObjectNode workflow = named("Sync orders").put("key", keyOfTheOther)
			.put("owner", LoginRequests.usernameOf(mongo, other));
		workflow.putArray("warnings").addObject().put("path", "/draft/order/0").put("code", "block-empty");

		MvcTestResult change = change(owner, key, FIRST_ETAG, workflow);

		assertThat(change).as("the change").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(change)).containsEntry("key", key)
			.containsEntry("name", "Sync orders")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, owner))
			.containsEntry("warnings", List.of());
		assertRead(owner, key, SECOND_ETAG, WorkflowRequests.fieldsOf(change));
		assertThat(StoredWorkflows.workflow(mongo, keyOfTheOther)).as("the other workflow").isEqualTo(otherBefore);
	}

	/** The second change has the revision number of the read before the first change. */
	@Test
	void changeGivesRevisionMismatchAndKeepsTheFirstChangeWhenIfMatchIsTheRevisionNumberBeforeAnotherChange() {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		MvcTestResult first = change(owner, key, FIRST_ETAG, named("Sync orders"));
		assertThat(first).as("the first change").hasStatusOk();

		MvcTestResult second = change(owner, key, FIRST_ETAG, named("Sync invoices"));

		LoginRequests.assertProblem(second, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		assertRead(owner, key, SECOND_ETAG, WorkflowRequests.fieldsOf(first));
		assertThat(etagsOf(change(owner, key, SECOND_ETAG, named("Sync invoices"))))
			.as("the header ETag of a change with the stored revision number")
			.containsExactly("\"3\"");
	}

	/** Core compares strongly: a weak entity tag of the stored revision number is no match. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "W/\"1\"", "\"2\"", "1" })
	void changeGivesRevisionMismatchAndKeepsNothingWhenIfMatchIsNotTheStrongEtagOfTheStoredRevision(String ifMatch) {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult change = change(owner, key, ifMatch, named("Sync orders"));

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		assertUnchanged(key, before);
	}

	@ParameterizedTest(name = "If-Match {0}")
	@NullSource
	@ValueSource(strings = "*")
	void changeGivesRevisionRequiredAndKeepsNothingWhenTheRequestHasNoIfMatchOrAStar(String ifMatch) {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult change = change(owner, key, ifMatch, named("Sync orders"));

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_REQUIRED, REVISION_REQUIRED);
		assertUnchanged(key, before);
	}

	/** With the stored revision number, the body gets its own error, so only the order of the checks decides. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("refusedBodies")
	void changeExaminesIfMatchBeforeTheBodyAndKeepsNothingWhenCoreRefusesTheBody(String form, String mediaType,
			byte[] body, HttpStatus status, String code) {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);

		LoginRequests.assertProblem(
				WorkflowRequests.change(mvc, owner.sessionJwt(), key, "\"7\"", mediaType, body),
				HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		LoginRequests.assertProblem(WorkflowRequests.change(mvc, owner.sessionJwt(), key, null, mediaType, body),
				HttpStatus.PRECONDITION_REQUIRED, REVISION_REQUIRED);
		LoginRequests.assertProblem(
				WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, mediaType, body), status, code);
		assertUnchanged(key, before);
	}

	/** The request has no {@code If-Match}: the access comes before the header and before the body. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("refusedBodies")
	void changeGivesWorkflowNotFoundWhenNoWorkflowHasTheKeyAndCoreRefusesTheBody(String form, String mediaType,
			byte[] body, HttpStatus status, String code) {
		MvcTestResult change = WorkflowRequests.change(mvc, aMember().sessionJwt(), UNKNOWN_KEY, null, mediaType, body);

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, NOT_FOUND);
	}

	static Stream<Arguments> refusedBodies() {
		String json = MediaType.APPLICATION_JSON_VALUE;
		return Stream.of(
				arguments("another media type", "text/plain", bytes(named("Sync orders").toString()),
						HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type"),
				arguments("a body of 1 byte more than 5 MB", json, WorkflowFixture.ofSize(LIMIT_BYTES + 1),
						HttpStatus.CONTENT_TOO_LARGE, "body-too-large"),
				arguments("a key 2 times in the body of a request", json,
						bytes(WorkflowFixture.withRequestBody("{ \"title\": \"a\", \"title\": \"b\" }")),
						HttpStatus.BAD_REQUEST, "invalid-workflow-body"),
				arguments("a workflow with an error", json, bytes(withAnUnknownField("Sync orders").toString()),
						HttpStatus.BAD_REQUEST, INVALID_WORKFLOW));
	}

	/** A list of 2,500,000 small numbers has approximately 5 MB in JSON and 32 MB in the form of MongoDB. */
	@Test
	void changeGivesStatus413AndKeepsNothingWhenTheWorkflowIsTooLargeForTheDatabase() {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);
		String workflow = WorkflowFixture.withRequestBody("[" + "1,".repeat(2_499_999) + "1]");
		assertThat(bytes(workflow).length).as("the size of the body").isLessThan(LIMIT_BYTES);

		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, workflow);

		LoginRequests.assertProblem(change, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertUnchanged(key, before);
	}

	/** Each request has the name of another workflow of the owner, so only the order of the checks decides. */
	@Test
	void changeExaminesTheNameLastAndKeepsNothingWhenAnotherWorkflowOfTheOwnerHasTheNameInAnyCase() {
		LoggedInUser owner = aMember();
		make(owner, named("Close Tickets"));
		String key = make(owner, named("Sync tickets"));
		assertThat(change(owner, key, FIRST_ETAG, named("Sync orders"))).as("the first change").hasStatusOk();
		Document before = StoredWorkflows.workflow(mongo, key);

		LoginRequests.assertProblem(change(owner, key, FIRST_ETAG, named("Close Tickets")),
				HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		LoginRequests.assertProblem(change(owner, key, null, named("Close Tickets")),
				HttpStatus.PRECONDITION_REQUIRED, REVISION_REQUIRED);
		LoginRequests.assertProblem(change(owner, key, SECOND_ETAG, withAnUnknownField("Close Tickets")),
				HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		for (String name : List.of("Close Tickets", "CLOSE TICKETS", "close tickets")) {
			LoginRequests.assertProblem(change(owner, key, SECOND_ETAG, named(name)), HttpStatus.CONFLICT,
					NAME_IN_USE);
		}
		assertUnchanged(key, before);
	}

	@Test
	void changeGivesTheNewNameWhenOnlyTheSameWorkflowOrAWorkflowOfAnotherOwnerHasTheName() {
		LoggedInUser owner = aMember();
		make(aMember(), named("Sync orders"));
		String key = make(owner, named("Sync tickets"));

		MvcTestResult otherCase = change(owner, key, FIRST_ETAG, named("SYNC TICKETS"));
		MvcTestResult nameOfAnotherOwner = change(owner, key, SECOND_ETAG, named("Sync orders"));

		assertThat(otherCase).as("the change of the case").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(otherCase)).containsEntry("name", "SYNC TICKETS");
		assertThat(nameOfAnotherOwner).as("the change to the name of another owner").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(nameOfAnotherOwner)).containsEntry("name", "Sync orders");
	}

	@Test
	void changeMakesTheOldNameAvailableAndTheNewNameNotWhenTheOwnerMakesWorkflowsAfterIt() {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));

		MvcTestResult change = change(owner, key, FIRST_ETAG, named("Sync orders"));

		assertThat(change).as("the change").hasStatusOk();
		LoginRequests.assertProblem(
				WorkflowRequests.make(mvc, owner.sessionJwt(), named("SYNC ORDERS").toString()), HttpStatus.CONFLICT,
				NAME_IN_USE);
		assertThat(make(owner, named("Sync tickets"))).as("the key of the workflow with the old name").isNotEqualTo(key);
	}

	/** The owner lost the access to the connector after the make. The changed node also has a new place in the order. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "none", "view" })
	void changeKeepsTheChangeWithAWarningWhenOnlyAnotherNodeAndANameChangeAndTheAccessLevelIsBelowExecute(
			String level) {
		LoggedInUser owner = aMember();
		SharedConnector connector = aConnectorSharedWith(owner);
		ObjectNode workflow = withAnOperationAndARequest(connector.key());
		String key = make(owner, workflow);
		share(connector, owner, level);
		nodeOf(workflow, "getTickets_1").put("name", "Get tickets");
		nodeOf(workflow, "request_1").put("method", "POST");
		ArrayNode order = (ArrayNode) workflow.at("/draft/order");
		order.add(order.remove(0));

		MvcTestResult change = change(owner, key, FIRST_ETAG, workflow);

		assertThat(change).as("the change").hasStatusOk();
		assertThat(findings(change, "warnings")).as("the warnings").containsExactly(notUsable("getTickets_1"));
		assertThat(WorkflowRequests.fieldsOf(change)).containsEntry("draft", draftOf(workflow.toString()));
		assertRead(owner, key, SECOND_ETAG, WorkflowRequests.fieldsOf(change));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "none", "view" })
	void changeGivesStatus400AndKeepsNothingWhenTheNodeOfTheConnectorChangesAndTheAccessLevelIsBelowExecute(
			String level) {
		LoggedInUser owner = aMember();
		SharedConnector connector = aConnectorSharedWith(owner);
		ObjectNode workflow = withAnOperationAndARequest(connector.key());
		String key = make(owner, workflow);
		share(connector, owner, level);
		Document before = StoredWorkflows.workflow(mongo, key);
		nodeOf(workflow, "getTickets_1").put("operation", "getTicketList");

		MvcTestResult change = change(owner, key, FIRST_ETAG, workflow);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(change, "errors")).as("the errors").containsExactly(notUsable("getTickets_1"));
		assertThat(findings(change, "warnings")).as("the warnings").isEmpty();
		assertUnchanged(key, before);
	}

	/** The database keeps some keys in another form, and the 2 texts of each number have the same value. */
	@Test
	void changeGivesAWarningWhenTheNodeHasKeysWithAMeaningForMongoDbAndTheSameNumbersWithOtherDigits() {
		LoggedInUser owner = aMember();
		SharedConnector connector = aConnectorSharedWith(owner);
		String workflow = WorkflowFixture.withNode("getTickets_1", """
				{ "type": "operation", "connector": "KEY", "method": "POST", "url": "{url}/tickets",
				  "request": { "body": "FILL" } }
				""".replace("KEY", connector.key())).toString();
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.replace("\"FILL\"",
				"{ \"$set\": { \"_class\": \"java.util.Date\" }, \"%\": 1, \"\": null, \"price\": 1.50 }")));
		share(connector, owner, "none");

		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				workflow.replace("\"FILL\"",
						"{ \"$set\": { \"_class\": \"java.util.Date\" }, \"%\": 1.0, \"\": null, \"price\": 1.5 }"));

		assertThat(change).as("the change").hasStatusOk();
		assertThat(findings(change, "warnings")).as("the warnings").containsExactly(notUsable("getTickets_1"));
	}

	/**
	 * The first node has no change, the second one has another method, the third one is new and names an unknown
	 * connector, and the last one is new and has no URL.
	 */
	@Test
	void changeGivesTheErrorsAndTheWarningOfTheCheckWithTheKeyAndKeepsNothingWhenNodesAreIncorrect() {
		LoggedInUser owner = aMember();
		SharedConnector connector = aConnectorSharedWith(owner);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation(connector.key()));
		nodes.put("createCI_1", operation(connector.key()));
		String key = make(owner, WorkflowFixture.withNodes(nodes));
		share(connector, owner, "none");
		Document before = StoredWorkflows.workflow(mongo, key);
		nodes.put("createCI_1", operation(connector.key()).replace("GET", "POST"));
		nodes.put("updateCI_1", operation("no-such-connector"));
		nodes.put("request_1", "{ \"type\": \"request\", \"method\": \"GET\" }");
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);

		MvcTestResult change = change(owner, key, FIRST_ETAG, workflow);
		MvcTestResult check = check(owner, workflow.put("key", key));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(change, "errors")).as("the errors")
			.containsExactlyInAnyOrder(notUsable("createCI_1"), notUsable("updateCI_1"),
					tuple("request_1", "/draft/nodes/request_1/url", "missing-field"));
		assertThat(findings(change, "warnings")).as("the warnings").containsExactly(notUsable("getTickets_1"));
		assertThat(check).as("the check with the key").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(check)).as("the check with the key")
			.containsEntry("errors", WorkflowRequests.fieldsOf(change).get("errors"))
			.containsEntry("warnings", WorkflowRequests.fieldsOf(change).get("warnings"));
		assertUnchanged(key, before);
	}

	/**
	 * Without the key, the same body is the body of a make, so each of its nodes is new. The key {@code null} gives the
	 * same response as no key.
	 */
	@Test
	void checkGivesAWarningWithTheKeyAndAnErrorWithoutItAndKeepsNothingWhenTheNodeHasNoChange() {
		LoggedInUser owner = aMember();
		SharedConnector connector = aConnectorSharedWith(owner);
		ObjectNode workflow = withAnOperationAndARequest(connector.key());
		String key = make(owner, workflow);
		share(connector, owner, "none");
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult withoutTheKey = check(owner, workflow);
		MvcTestResult withTheKeyNull = check(owner, workflow.deepCopy().putNull("key"));
		MvcTestResult withTheKey = check(owner, workflow.deepCopy().put("name", "Sync orders").put("key", key));

		assertThat(withTheKey).as("the check with the key").hasStatusOk();
		assertThat(findings(withTheKey, "errors")).as("the errors with the key").isEmpty();
		assertThat(findings(withTheKey, "warnings")).as("the warnings with the key")
			.containsExactly(notUsable("getTickets_1"));
		assertThat(withoutTheKey).as("the check without the key").hasStatusOk();
		assertThat(findings(withoutTheKey, "errors")).as("the errors without the key")
			.containsExactly(notUsable("getTickets_1"));
		assertThat(withTheKeyNull).as("the check with the key null").hasStatusOk();
		assertThat(LoginRequests.bodyOf(withTheKeyNull)).as("the body of the check with the key null")
			.isEqualTo(LoginRequests.bodyOf(withoutTheKey));
		assertUnchanged(key, before);
	}

	/** The list holds the key of a workflow of the sender, but the list itself is no key. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "5", "[ \"KEY\" ]", "{ \"key\": \"KEY\" }", "true", "\"\"" })
	void checkGivesWorkflowNotFoundWhenTheFieldKeyHoldsAValueThatIsNotTheKeyOfAWorkflow(String value) {
		LoggedInUser sender = aMember();
		String key = make(sender, named("Sync tickets"));
		String workflow = named("Sync orders").put("key", "FILL").toString()
			.replace("\"FILL\"", value.replace("KEY", key));

		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow);

		LoginRequests.assertProblem(check, HttpStatus.NOT_FOUND, NOT_FOUND);
	}

	/**
	 * The test compares the change and the check for the workflow of another owner with the same requests after the
	 * workflow is gone, so that the 2 responses can be equal in each byte. A request without {@code If-Match} gets 404
	 * too.
	 */
	@Test
	void changeAndCheckGiveTheResponseOfAnUnknownKeyAndKeepNothingWhenTheWorkflowBelongsToAnotherOwner() {
		String key = make(aMember(), named("Sync tickets"));
		LoggedInUser other = aMember();
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult changeOfAnother = change(other, key, FIRST_ETAG, named("Sync orders"));
		MvcTestResult withoutIfMatch = change(other, key, null, named("Sync orders"));
		MvcTestResult checkOfAnother = check(other, named("Sync orders").put("key", key));

		assertUnchanged(key, before);
		long removed = mongo.getCollection(StoredWorkflows.COLLECTION).deleteOne(new Document("_id", key))
			.getDeletedCount();
		assertThat(removed).as("the removed workflows").isEqualTo(1L);
		MvcTestResult changeOfUnknown = change(other, key, FIRST_ETAG, named("Sync orders"));
		MvcTestResult checkOfUnknown = check(other, named("Sync orders").put("key", key));
		for (MvcTestResult response : List.of(changeOfAnother, withoutIfMatch, checkOfAnother, changeOfUnknown,
				checkOfUnknown)) {
			LoginRequests.assertProblem(response, HttpStatus.NOT_FOUND, NOT_FOUND);
			assertThat(etagsOf(response)).as("the header ETag").isEmpty();
		}
		assertThat(LoginRequests.bodyOf(changeOfAnother)).as("the body of the change")
			.isEqualTo(LoginRequests.bodyOf(changeOfUnknown));
		assertThat(LoginRequests.bodyOf(checkOfAnother)).as("the body of the check")
			.isEqualTo(LoginRequests.bodyOf(checkOfUnknown));
	}

	/** The test moves the stored workflow to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void changeAndCheckGiveWorkflowNotFoundToTheOwnerAndTheTenantAdminWhenTheWorkflowIsInAnotherTenant() {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		StoredWorkflows.setField(mongo, key, "tenantId", "another-tenant");
		Document before = StoredWorkflows.workflow(mongo, key);

		for (String sessionJwt : List.of(owner.sessionJwt(), LoginRequests.sessionJwtOfTheDefaultAdmin(mvc))) {
			LoginRequests.assertProblem(
					WorkflowRequests.change(mvc, sessionJwt, key, FIRST_ETAG, named("Sync orders").toString()),
					HttpStatus.NOT_FOUND, NOT_FOUND);
			LoginRequests.assertProblem(
					WorkflowRequests.check(mvc, sessionJwt, named("Sync orders").put("key", key).toString()),
					HttpStatus.NOT_FOUND, NOT_FOUND);
		}

		assertUnchanged(key, before);
	}

	/** The owner stays the owner. The new node has a connector that only the tenant admin can use, not the owner. */
	@Test
	void changeGivesTheReadFormAndKeepsTheOwnerWhenTheTenantAdminChangesAWorkflowOfAnotherOwner() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, aMember());
		String key = make(owner, named("Sync tickets"));
		ObjectNode workflow = withAnOperationAndARequest(connector).put("name", "Sync orders");

		MvcTestResult change = change(admin, key, FIRST_ETAG, workflow);

		assertThat(change).as("the change of the tenant admin").hasStatusOk();
		assertThat(etagsOf(change)).as("the header ETag").containsExactly(SECOND_ETAG);
		assertThat(WorkflowRequests.fieldsOf(change)).containsEntry("name", "Sync orders")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, owner))
			.containsEntry("draft", draftOf(workflow.toString()))
			.containsEntry("warnings", List.of());
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read).as("the read of the owner").hasStatusOk();
		assertThat(etagsOf(read)).as("the header ETag of the read").containsExactly(SECOND_ETAG);
		assertThat(findings(read, "warnings")).as("the warnings of the owner")
			.containsExactly(notUsable("getTickets_1"));
	}

	/** The names of the tenant admin do not count for a workflow of another owner. */
	@Test
	void changeComparesTheNameWithTheWorkflowsOfTheOwnerWhenTheTenantAdminSendsIt() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		make(owner, named("Close tickets"));
		make(admin, named("Admin tickets"));
		String key = make(owner, named("Sync tickets"));

		MvcTestResult nameOfTheOwner = change(admin, key, FIRST_ETAG, named("Close tickets"));
		MvcTestResult nameOfTheAdmin = change(admin, key, FIRST_ETAG, named("Admin tickets"));

		LoginRequests.assertProblem(nameOfTheOwner, HttpStatus.CONFLICT, NAME_IN_USE);
		assertThat(nameOfTheAdmin).as("the change to a name of the tenant admin").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(nameOfTheAdmin)).containsEntry("name", "Admin tickets")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, owner));
	}

	/** No OpenCelium user can use a deleted connector, so the node without a change gives a warning to the admin too. */
	@Test
	void checkComparesTheNodesWithTheStoredWorkflowWhenTheTenantAdminSendsTheKeyOfAnotherOwner() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		ObjectNode workflow = withAnOperationAndARequest(connector);
		String key = make(owner, workflow);
		assertThat(ConnectorRequests.delete(mvc, owner.sessionJwt(), connector)).as("the delete of the connector")
			.hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult check = check(anAdmin(), workflow.put("key", key));

		assertThat(check).as("the check of the tenant admin").hasStatusOk();
		assertThat(findings(check, "errors")).as("the errors").isEmpty();
		assertThat(findings(check, "warnings")).as("the warnings").containsExactly(notUsable("getTickets_1"));
	}

	/** Core accepts the session JWT of the deleted owner until it expires. */
	@Test
	void changeGivesTheReadFormToTheNewOwnerAndWorkflowNotFoundToTheOldOwnerWhenTheOldOwnerWasDeleted() {
		LoggedInUser oldOwner = aMember();
		LoggedInUser newOwner = aMember();
		String key = make(oldOwner, named("Sync tickets"));
		assertThat(UserRequests.delete(mvc, anAdmin().sessionJwt(), oldOwner.userId(), newOwner.userId()))
			.as("the delete of the old owner")
			.hasStatus(HttpStatus.NO_CONTENT);
		Document moved = StoredWorkflows.workflow(mongo, key);

		MvcTestResult changeOfTheOldOwner = change(oldOwner, key, FIRST_ETAG, named("Sync orders"));

		LoginRequests.assertProblem(changeOfTheOldOwner, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertUnchanged(key, moved);
		MvcTestResult changeOfTheNewOwner = change(newOwner, key, FIRST_ETAG, named("Sync orders"));
		assertThat(changeOfTheNewOwner).as("the change of the new owner").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(changeOfTheNewOwner)).containsEntry("name", "Sync orders")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, newOwner));
		assertRead(newOwner, key, SECOND_ETAG, WorkflowRequests.fieldsOf(changeOfTheNewOwner));
	}

	/** The session JWT of the deleted tenant admin has the role {@code ADMIN} until it expires. */
	@Test
	void changeAndCheckGiveStatus401WithoutABodyAndKeepNothingWhenTheTenantAdminWasDeletedAfterItsLogin() {
		String key = make(aMember(), named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);
		LoggedInUser admin = anAdmin();
		DeleteResult deleted = mongo.remove(new Query(where("_id").is(admin.userId())), UserDocument.class);
		assertThat(deleted.getDeletedCount()).as("the deleted user documents").isEqualTo(1);

		MvcTestResult change = change(admin, key, FIRST_ETAG, named("Sync orders"));
		MvcTestResult check = check(admin, named("Sync orders").put("key", key));

		for (MvcTestResult response : List.of(change, check)) {
			assertThat(response).hasStatus(HttpStatus.UNAUTHORIZED)
				.headers()
				.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
						values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
			assertThat(response).bodyText().isEmpty();
		}
		assertUnchanged(key, before);
	}

	/** The owner had the role {@code MEMBER} at the make, and its later session JWT has no role. */
	@Test
	void changeNeedsASessionJwtAndNoRoleWhenTheOwnerChangesTheWorkflow() {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);
		String withoutARole = SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, owner.userId(), Set.of());

		MvcTestResult withoutASession = mvc.put()
			.uri(WorkflowRequests.PATH + "/{key}", key)
			.header(HttpHeaders.IF_MATCH, FIRST_ETAG)
			.contentType(MediaType.APPLICATION_JSON)
			.content(named("Sync orders").toString())
			.exchange();

		assertThat(withoutASession).as("the change without a session JWT").hasStatus(HttpStatus.UNAUTHORIZED);
		assertUnchanged(key, before);
		assertThat(WorkflowRequests.change(mvc, withoutARole, key, FIRST_ETAG, named("Sync orders").toString()))
			.as("the change without a role")
			.hasStatusOk();
	}

	/**
	 * An operator can set these levels to follow a request. The web layer of Spring then writes the text of the object
	 * of each response to the log. The data access of Spring writes the values of an update of the database only for some
	 * of its operations, so the test also fails when a change uses one of these.
	 */
	@Test
	void changeAndCheckShowNoValueOfANodeInTheLogWhenTheWebLogIsAtTraceAndTheDataAccessAndCoreLogsAreAtDebug(
			CapturedOutput output) {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		String marker = marker();
		ObjectNode workflow = WorkflowFixture.withNode("request_1", """
				{ "type": "request", "name": "MARKER", "method": "POST", "url": "https://api.example.com/MARKER",
				  "request": { "query": { "state": "MARKER" }, "header": { "X-Api-Key": "MARKER" },
				    "body": { "text": "MARKER" } } }
				""".replace("MARKER", marker));
		ObjectNode incorrect = workflow.deepCopy();
		nodeOf(incorrect, "request_1").put("colour", marker);
		setLogLevel("org.springframework.web", LogLevel.TRACE);
		setLogLevel("org.springframework.data.mongodb", LogLevel.DEBUG);
		setLogLevel("io.opencelium", LogLevel.DEBUG);

		MvcTestResult kept = change(owner, key, FIRST_ETAG, workflow);
		MvcTestResult withAnOldRevision = change(owner, key, FIRST_ETAG, workflow);
		MvcTestResult refused = change(owner, key, SECOND_ETAG, incorrect);
		MvcTestResult check = check(owner, incorrect.put("key", key));

		assertThat(kept).as("the change that core keeps").hasStatusOk();
		LoginRequests.assertProblem(withAnOldRevision, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(refused).bodyText().doesNotContain(marker);
		assertThat(check).as("the check").hasStatusOk().bodyText().doesNotContain(marker);
		assertThat(output.getAll().lines()).as("the log lines of Spring at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE ") && line.contains("o.s."));
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/**
	 * The database refuses the workflow name of the test with a rule of the collection. The text of that refusal can
	 * hold a value of the workflow, and the marker is also a value of the node.
	 */
	@Test
	void changeGivesStatus500WithoutAValueInTheResponseAndInTheLogWhenTheDatabaseRefusesTheChange(
			CapturedOutput output) {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);
		String marker = marker();
		ObjectNode workflow = WorkflowFixture.withNode("request_1", REQUEST).put("name", marker);
		WorkflowFixture.setRequestBody(workflow, "request_1", "{ \"text\": \"" + marker + "\" }");

		MvcTestResult change;
		setRuleOfTheCollection(new Document("name", new Document("$ne", marker)));
		try {
			change = change(owner, key, FIRST_ETAG, workflow);
		}
		finally {
			setRuleOfTheCollection(new Document());
		}

		LoginRequests.assertProblem(change, HttpStatus.INTERNAL_SERVER_ERROR, "change-failed");
		assertThat(change).bodyText().doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
		assertUnchanged(key, before);
	}

	/** MongoDB refuses each document of the workflows that does not match the rule; an empty rule permits each one. */
	private void setRuleOfTheCollection(Document rule) {
		mongo.getDb().runCommand(new Document("collMod", StoredWorkflows.COLLECTION).append("validator", rule));
	}

	private void setLogLevel(String logger, LogLevel level) {
		levelsBefore.putIfAbsent(logger, logging.getLoggerConfiguration(logger).getConfiguredLevel());
		logging.setLogLevel(logger, level);
	}

	private MvcTestResult change(LoggedInUser sender, String key, String ifMatch, ObjectNode workflow) {
		return WorkflowRequests.change(mvc, sender.sessionJwt(), key, ifMatch, workflow.toString());
	}

	private MvcTestResult check(LoggedInUser sender, ObjectNode workflow) {
		return WorkflowRequests.check(mvc, sender.sessionJwt(), workflow.toString());
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	/** The read gives the header {@code ETag} and the read form. */
	private void assertRead(LoggedInUser reader, String key, String etag, Map<String, Object> readForm) {
		MvcTestResult read = WorkflowRequests.read(mvc, reader.sessionJwt(), key);
		assertThat(read).as("the read after the change").hasStatusOk();
		assertThat(etagsOf(read)).as("the header ETag of the read").containsExactly(etag);
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read after the change").isEqualTo(readForm);
	}

	/** The document has each field of before, also the revision number. */
	private void assertUnchanged(String key, Document before) {
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow after the request").isEqualTo(before);
	}

	private static List<String> etagsOf(MvcTestResult response) {
		return response.getResponse().getHeaders(HttpHeaders.ETAG);
	}

	/** Each entry of the field {@code errors} or {@code warnings}: the alias, the JSON Pointer and the code. */
	private static List<Tuple> findings(MvcTestResult response, String field) {
		assertThat(WorkflowRequests.fieldsOf(response).get(field)).as("the field %s", field).isInstanceOf(List.class);
		return ((List<?>) WorkflowRequests.fieldsOf(response).get(field)).stream()
			.map(entry -> (Map<?, ?>) entry)
			.map(entry -> tuple(entry.get("alias"), entry.get("path"), entry.get("code")))
			.toList();
	}

	/** The error or the warning of the connector of the node with the alias. */
	private static Tuple notUsable(String alias) {
		return tuple(alias, "/draft/nodes/" + alias + "/connector", "connector-not-usable");
	}

	private static Object draftOf(String workflow) {
		return WorkflowRequests.fieldsOf(workflow).get("draft");
	}

	/** A correct workflow with the name and 1 raw request. */
	private static ObjectNode named(String name) {
		return WorkflowFixture.withNode("request_1", REQUEST).put("name", name);
	}

	/** A workflow with the name and with 1 error, a field that its node cannot have. */
	private static ObjectNode withAnUnknownField(String name) {
		ObjectNode workflow = named(name);
		nodeOf(workflow, "request_1").put("colour", "red");
		return workflow;
	}

	/** A correct workflow: the connector operation {@code getTickets_1}, and then the raw request {@code request_1}. */
	private static ObjectNode withAnOperationAndARequest(String connector) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation(connector));
		nodes.put("request_1", REQUEST);
		return WorkflowFixture.withNodes(nodes);
	}

	/** A connector operation without a rule to break other than the rule of its connector. */
	private static String operation(String connector) {
		return """
				{ "type": "operation", "connector": "KEY", "operation": "getTicket", "method": "GET",
				  "url": "{url}/tickets", "request": { "header": { "Authorization": "{authorization}" } } }
				""".replace("KEY", connector);
	}

	private static ObjectNode nodeOf(ObjectNode workflow, String alias) {
		return (ObjectNode) workflow.at("/draft/nodes/" + alias);
	}

	/** The JSON text of the workflow with keys that have a meaning for MongoDB in place of the text {@code FILL}. */
	private static String withTheReservedKeys(ObjectNode workflow) {
		return workflow.toString().replace("\"FILL\"", """
				{ "a.b": 1, "$set": { "name": "x" }, "owner": { "$ref": "users", "$id": "5" },
				  "_class": "io.opencelium.core.user.store.UserDocument", "%": 3, "%$set": 4, "": 5, "price": 1.50,
				  "items": [ { "_id": "507f1f77bcf86cd799439011" } ], "_id": "507f1f77bcf86cd799439011" }
				""");
	}

	private static byte[] bytes(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

	/** A text that occurs in no other place. */
	private static String marker() {
		return "Marker" + UUID.randomUUID().toString().replace("-", "");
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** A new OpenCelium user with the role {@code ADMIN}, a tenant admin, logged in. */
	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	/** A new connector of a new OpenCelium user, on which the other user has the access level {@code execute}. */
	private SharedConnector aConnectorSharedWith(LoggedInUser user) {
		LoggedInUser connectorOwner = aMember();
		SharedConnector connector = new SharedConnector(connectorOwner,
				ConnectorRequests.makeWithANewInvoker(mvc, connectorOwner));
		share(connector, user, "execute");
		return connector;
	}

	/** @param level the new access level of the user on the connector; {@code none} removes the ACL entry */
	private void share(SharedConnector connector, LoggedInUser user, String level) {
		assertThat(ConnectorRequests.share(mvc, connector.owner().sessionJwt(), connector.key(),
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level)))
			.as("the share with the access level %s", level)
			.hasStatusOk();
	}

	/**
	 * A connector of another OpenCelium user than the owner of the workflow.
	 *
	 * @param owner the owner of the connector
	 * @param key   the connector key
	 */
	private record SharedConnector(LoggedInUser owner, String key) {

	}

}
