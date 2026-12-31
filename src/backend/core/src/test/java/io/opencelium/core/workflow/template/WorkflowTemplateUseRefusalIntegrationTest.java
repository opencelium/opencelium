package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@MongoIntegrationTest
@AutoConfigureMockMvc
@Import(StepBeforeTheBody.class)
class WorkflowTemplateUseRefusalIntegrationTest {

	private static final String INVALID = "invalid-workflow";

	private static final String TOO_LARGE = "body-too-large";

	/// 5 MB, the largest workflow and the largest body of a workflow request.
	private static final int LARGEST_BYTES = 5_242_880;

	private static final String UNKNOWN_KEY = "no-such-connector";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowTemplateUseRefusalIntegrationTest.class, () -> dataDir);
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
	StepBeforeTheBody lateBody;

	@AfterEach
	void removeTheStep() {
		lateBody.clear();
	}

	@Test
	void useNamesEachIncorrectPlaceAndKeepsNoWorkflowWhenOnePlaceIsMissingAndOneIsUnknown() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String template = makeATemplateWith2Places(owner, connector);

		MvcTestResult use = use(owner, template, Map.of("ticketSystem", connector, "otherSystem", connector));

		LoginRequests.assertProblem(use, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(errorsOf(use)).allSatisfy(error -> assertThat(error).containsOnlyKeys("path", "code", "message"))
			.extracting(error -> error.get("path"), error -> error.get("code"))
			.containsExactlyInAnyOrder(tuple("/connectors/cmdb", "place-without-connector"),
					tuple("/connectors/otherSystem", "unknown-place"));
		assertThat(WorkflowRequests.fieldsOf(use)).containsEntry("warnings", List.of());
		assertKeepsOnlyTheFirstWorkflow(owner);
	}

	/// 2 nodes have the connector of the place `ticketSystem`. The response does not show that the connector exists.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "none", "view" })
	void useGivesTheResponseOfAnUnknownConnectorWhenTheAccessLevelIsBelowExecute(String level) {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String template = makeATemplateWith2Places(owner, connector);
		String ofTheOther = ConnectorRequests.makeWithANewInvoker(mvc, other);
		ConnectorRequests.shareEach(mvc, mongo, other, owner, level, ofTheOther);

		MvcTestResult use = use(owner, template, Map.of("ticketSystem", ofTheOther, "cmdb", connector));

		LoginRequests.assertProblem(use, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(errorsOf(use)).extracting(error -> error.get("path"), error -> error.get("code"))
			.containsExactly(tuple("/connectors/ticketSystem", "connector-not-usable"));
		MvcTestResult ofAnUnknownKey = use(owner, template, Map.of("ticketSystem", UNKNOWN_KEY, "cmdb", connector));
		assertThat(LoginRequests.bodyOf(use)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
		assertKeepsOnlyTheFirstWorkflow(owner);
	}

	/// No request keeps such a draft, but a rule of a later version can refuse a draft of today. The use without a
	/// connector for each place also has an empty workflow name.
	@Test
	void useNamesTheErrorOfTheDraftOnlyWhenEachPlaceHasAConnector() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String template = makeATemplateWith2Places(owner, connector);
		WorkflowTemplateRequests.setField(mongo, template, "nodes.request_1.colour", "red");

		MvcTestResult without1Place = WorkflowTemplateRequests.use(mvc, owner.sessionJwt(), template,
				WorkflowTemplateRequests.useBody("", Map.of("ticketSystem", connector)).toString());
		MvcTestResult withEachPlace = use(owner, template, Map.of("ticketSystem", connector, "cmdb", connector));

		LoginRequests.assertProblem(without1Place, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(errorsOf(without1Place)).extracting(error -> error.get("path"), error -> error.get("code"))
			.containsExactly(tuple("/connectors/cmdb", "place-without-connector"));
		LoginRequests.assertProblem(withEachPlace, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(errorsOf(withEachPlace))
			.extracting(error -> error.get("alias"), error -> error.get("path"), error -> error.get("code"))
			.containsExactly(tuple("request_1", "/draft/nodes/request_1/colour", "unknown-field"));
		assertKeepsOnlyTheFirstWorkflow(owner);
	}

	@Test
	void useNamesTheReferenceAndKeepsNoWorkflowWhenTheGlobalVariableDoesNotExistAnyMore() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String name = GlobalVariableRequests.aName();
		String variable = makeVariable(owner, name);
		String workflow = makeWorkflow(owner, withAGlobalVariable(connector, name));
		String template = makeTemplate(owner, workflow);
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), workflow)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);
		assertThat(GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable))
			.as("the delete of the global variable")
			.hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult use = use(owner, template, Map.of("connector_1", connector));

		assertRefusesTheGlobalVariable(use, "global-variable-not-usable");
		assertThat(StoredWorkflows.countOf(mongo, owner)).as("the workflows of the owner").isZero();
	}

	@Test
	void useNamesTheReferenceAndKeepsNoWorkflowWhenTheGlobalVariableIsOnlyForTheFirstWorkflow() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String name = GlobalVariableRequests.aName();
		String variable = makeVariable(owner, name);
		String workflow = makeWorkflow(owner, withAGlobalVariable(connector, name));
		String template = makeTemplate(owner, workflow);
		GlobalVariableRequests.change(mvc, owner, variable, GlobalVariableRequests.limitChange(workflow));

		MvcTestResult use = use(owner, template, Map.of("connector_1", connector));

		assertRefusesTheGlobalVariable(use, "global-variable-outside-limit");
		assertKeepsOnlyTheFirstWorkflow(owner);
	}

	@Test
	void useGivesNameInUseAndKeepsNoWorkflowWhenTheSenderHasTheWorkflowNameAlsoInOtherCase() {
		LoggedInUser owner = aMember();
		String template = makeATemplateWithoutAPlace(owner);

		for (String name : List.of("Sync tickets", "SYNC TICKETS", "sync tickets")) {
			MvcTestResult use = WorkflowTemplateRequests.use(mvc, owner.sessionJwt(), template,
					WorkflowTemplateRequests.useBody(name, Map.of()).toString());

			LoginRequests.assertProblem(use, HttpStatus.CONFLICT, "workflow-name-in-use");
		}
		assertKeepsOnlyTheFirstWorkflow(owner);
	}

	/// The make of a workflow ignores some of these fields, for example `owner`.
	@ParameterizedTest(name = "{1}: {2}")
	@MethodSource("incorrectBodies")
	void useNamesTheFieldAndKeepsNoWorkflowWhenAFieldOfTheBodyIsIncorrect(String body, String path, String code) {
		LoggedInUser owner = aMember();
		String template = makeATemplateWithoutAPlace(owner);

		MvcTestResult use = WorkflowTemplateRequests.use(mvc, owner.sessionJwt(), template, body);

		LoginRequests.assertProblem(use, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(errorsOf(use)).extracting(error -> error.get("path"), error -> error.get("code"))
			.containsExactly(tuple(path, code));
		assertKeepsOnlyTheFirstWorkflow(owner);
	}

	static Stream<Arguments> incorrectBodies() {
		String withAName = "{ \"name\": \"%s\", \"connectors\": {} }";
		String withAField = "{ \"name\": \"Tickets Berlin\", \"connectors\": {}, \"%s\": %s }";
		return Stream.of(arguments("{ \"connectors\": {} }", "/name", "missing-field"),
				arguments("{ \"name\": 5, \"connectors\": {} }", "/name", "wrong-type"),
				arguments(withAName.formatted(""), "/name", "outside-limits"),
				arguments(withAName.formatted("n".repeat(101)), "/name", "outside-limits"),
				arguments(withAName.formatted("Tickets\\u0007"), "/name", "control-character"),
				arguments(withAField.formatted("description", "\"" + "d".repeat(1_001) + "\""), "/description",
						"outside-limits"),
				arguments(withAField.formatted("settings", "{}"), "/settings", "unknown-field"),
				arguments(withAField.formatted("draft", "{}"), "/draft", "unknown-field"),
				arguments(withAField.formatted("owner", "\"anna@acme.com\""), "/owner", "unknown-field"),
				arguments(withAField.formatted("key", "\"4d1e90\""), "/key", "unknown-field"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[]", "workflow",
			"{ \"name\": \"Tickets Berlin\", \"name\": \"Tickets Berlin\", \"connectors\": {} }" })
	void useGivesInvalidBodyAndKeepsNoWorkflowWhenTheBodyRepeatsAKeyOrIsNoJsonObject(String body) {
		LoggedInUser owner = aMember();
		String template = makeATemplateWithoutAPlace(owner);

		LoginRequests.assertProblem(WorkflowTemplateRequests.use(mvc, owner.sessionJwt(), template, body),
				HttpStatus.BAD_REQUEST, "invalid-workflow-body");
		assertKeepsOnlyTheFirstWorkflow(owner);
	}

	@Test
	void useGivesStatus415AndKeepsNoWorkflowWhenTheMediaTypeIsNotJson() {
		LoggedInUser owner = aMember();
		String template = makeATemplateWithoutAPlace(owner);

		MvcTestResult use = WorkflowTemplateRequests.use(mvc, owner.sessionJwt(), template, "text/plain",
				WorkflowTemplateRequests.useBody("Tickets Berlin", Map.of()).toString());

		LoginRequests.assertProblem(use, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertKeepsOnlyTheFirstWorkflow(owner);
	}

	/// Spaces after the JSON object fill the body. MockMvc adds no `Content-Length` to a request with
	/// `Transfer-Encoding`, so core knows the size of such a body only after the read.
	@ParameterizedTest(name = "with the header {0}")
	@ValueSource(strings = { HttpHeaders.CONTENT_LENGTH, HttpHeaders.TRANSFER_ENCODING })
	void useGivesStatus413AndKeepsNoWorkflowWhenTheBodyIsOneByteLargerThan5Mb(String header) {
		LoggedInUser owner = aMember();
		String template = makeATemplateWithoutAPlace(owner);
		String json = WorkflowTemplateRequests.useBody("Tickets Berlin", Map.of()).toString();
		String largest = json + " ".repeat(LARGEST_BYTES - json.length());

		MvcTestResult tooLarge = useWithHeader(owner, template, header, largest + " ");

		LoginRequests.assertProblem(tooLarge, HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
		assertKeepsOnlyTheFirstWorkflow(owner);
		WorkflowRequests.keyOf(useWithHeader(owner, template, header, largest));
	}

	/// All parts of the workflow without the text need less than 2,000 bytes.
	@Test
	void useGivesStatus413AndKeepsNoWorkflowOnlyWhenTheNewWorkflowIsLargerThan5Mb() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": "a" } }
				"""));
		String template = makeTemplate(owner, workflow);
		String storedBody = "nodes.request_1.request.body";

		WorkflowTemplateRequests.setField(mongo, template, storedBody, "x".repeat(LARGEST_BYTES));
		MvcTestResult ofTheLarger = use(owner, template, Map.of());

		LoginRequests.assertProblem(ofTheLarger, HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
		assertKeepsOnlyTheFirstWorkflow(owner);
		WorkflowTemplateRequests.setField(mongo, template, storedBody, "x".repeat(LARGEST_BYTES - 2_000));
		WorkflowRequests.keyOf(use(owner, template, Map.of()));
	}

	/// The error of the unknown place would show that the workflow template exists. The test removes the workflow
	/// template after the first use, so that the 2 responses for 1 key can be equal.
	@Test
	void useGivesTheResponseOfAnUnknownKeyWhenTheSenderHasAccessOnlyToTheFirstWorkflow() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String workflow = makeWorkflow(owner,
				WorkflowFixture.withEachNodeType(ConnectorRequests.makeWithANewInvoker(mvc, owner)));
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, other), "admin")))
			.as("the share of the workflow")
			.hasStatusOk();
		String template = makeTemplate(owner, workflow);

		MvcTestResult withoutAccess = use(other, template, Map.of("otherSystem", UNKNOWN_KEY));

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, "workflow-template-not-found");
		mongo.getCollection(WorkflowTemplateRequests.COLLECTION).deleteMany(new Document("owner", owner.userId()));
		MvcTestResult ofAnUnknownKey = use(other, template, Map.of("otherSystem", UNKNOWN_KEY));
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, "workflow-template-not-found");
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
		assertThat(StoredWorkflows.countOf(mongo, other)).as("the workflows of the sender").isZero();
	}

	/// A user can lose the role after the make of the workflow template, and then still owns it.
	@Test
	void useGivesAccessDeniedAndKeepsNoWorkflowWhenTheOwnerOfTheWorkflowTemplateHasNoRole() {
		LoggedInUser withoutARole = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);
		String template = makeATemplateWithoutAPlace(aMember());
		WorkflowTemplateRequests.setField(mongo, template, "owner", withoutARole.userId());

		LoginRequests.assertProblem(use(withoutARole, template, Map.of()), HttpStatus.FORBIDDEN, "access-denied");
		assertThat(StoredWorkflows.countOf(mongo, withoutARole)).as("the workflows of the sender").isZero();
	}

	/// The list waits 5 seconds for the end of the use, whose body arrives only after the response of the list.
	@Test
	void listGivesWorkflowsBusyWhenAUseOfTheSameUserDoesNotEnd() {
		LoggedInUser owner = aMember();
		String template = makeATemplateWithoutAPlace(owner);
		AtomicReference<MvcTestResult> list = new AtomicReference<>();
		lateBody.set(() -> list.set(WorkflowRequests.list(mvc, owner.sessionJwt())));

		MvcTestResult use = use(owner, template, Map.of());

		WorkflowRequests.keyOf(use);
		LoginRequests.assertProblem(list.get(), HttpStatus.SERVICE_UNAVAILABLE, "workflows-busy");
	}

	/// The same request passes after the unlock, so only the lock refuses it.
	@Test
	void useGivesAccessDeniedAndKeepsNoWorkflowWhenTheSenderIsLocked() {
		String template = makeATemplateWithoutAPlace(aMember());
		LoggedInUser sender = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		UserRequests.changeAsTheDefaultAdmin(mvc, sender, "{\"locked\": true}");

		MvcTestResult whileLocked = use(sender, template, Map.of());

		LoginRequests.assertProblem(whileLocked, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(StoredWorkflows.countOf(mongo, sender)).as("the workflows of the sender").isZero();
		UserRequests.changeAsTheDefaultAdmin(mvc, sender, "{\"locked\": false}");
		WorkflowRequests.keyOf(use(sender, template, Map.of()));
	}

	@Test
	void useGivesStatus401WithoutABodyAndKeepsNoWorkflowWhenTheSenderWasDeleted() {
		String template = makeATemplateWithoutAPlace(aMember());
		LoggedInUser sender = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		UserRequests.deleteAsTheDefaultAdmin(mvc, sender);

		MvcTestResult use = use(sender, template, Map.of());

		LoginRequests.assertUnauthorized(use);
		assertThat(StoredWorkflows.countOf(mongo, sender)).as("the workflows of the sender").isZero();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private String makeWorkflow(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	private String makeTemplate(LoggedInUser owner, String workflow) {
		return makeTemplate(owner, WorkflowTemplateRequests.body("Tickets to CMDB", workflow));
	}

	private String makeTemplate(LoggedInUser owner, ObjectNode body) {
		return WorkflowTemplateRequests
			.keyOf(WorkflowTemplateRequests.make(mvc, owner.sessionJwt(), body.toString()));
	}

	private String makeATemplateWithoutAPlace(LoggedInUser owner) {
		return makeTemplate(owner, makeWorkflow(owner, WorkflowFixture.withASequence()));
	}

	/// The place `ticketSystem` has 2 nodes and the given connector, and the place `cmdb` has 1 node and another one.
	private String makeATemplateWith2Places(LoggedInUser owner, String tickets) {
		String invoker = JsonPath.read(
				LoginRequests.bodyOf(ConnectorRequests.read(mvc, owner.sessionJwt(), tickets)), "$.invoker");
		String objects = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Objects Prod");
		ObjectNode body = WorkflowTemplateRequests.body("Tickets to CMDB",
				makeWorkflow(owner, WorkflowFixture.withEachNodeType(tickets, objects)));
		body.putObject("connectors").put(tickets, "ticketSystem").put(objects, "cmdb");
		return makeTemplate(owner, body);
	}

	private String makeVariable(LoggedInUser owner, String name) {
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "5").toString()));
	}

	private static ObjectNode withAGlobalVariable(String connector, String name) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/tickets" }
				""".formatted(connector));
		nodes.put("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": { "limit": "{#global.%s}" } } }
				""".formatted(name));
		return WorkflowFixture.withNodes(nodes);
	}

	private MvcTestResult use(LoggedInUser sender, String template, Map<String, String> connectors) {
		return WorkflowTemplateRequests.use(mvc, sender.sessionJwt(), template,
				WorkflowTemplateRequests.useBody("Tickets Berlin", connectors).toString());
	}

	private MvcTestResult useWithHeader(LoggedInUser sender, String template, String header, String body) {
		return mvc.post()
			.uri(WorkflowTemplateRequests.USE_PATH, template)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sender.sessionJwt())
			.header(header, HttpHeaders.CONTENT_LENGTH.equals(header) ? body.length() : "chunked")
			.contentType(MediaType.APPLICATION_JSON)
			.content(body)
			.exchange();
	}

	private static void assertRefusesTheGlobalVariable(MvcTestResult use, String code) {
		LoginRequests.assertProblem(use, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(errorsOf(use))
			.extracting(error -> error.get("alias"), error -> error.get("path"), error -> error.get("code"))
			.containsExactly(tuple("request_1", "/draft/nodes/request_1/request/body/limit", code));
	}

	private void assertKeepsOnlyTheFirstWorkflow(LoggedInUser owner) {
		assertThat(StoredWorkflows.countOf(mongo, owner)).as("the workflows of the owner").isEqualTo(1);
	}

	private static List<Map<String, Object>> errorsOf(MvcTestResult response) {
		return JsonPath.read(LoginRequests.bodyOf(response), "$.errors");
	}

}
