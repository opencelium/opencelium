package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import org.bson.Document;
import org.bson.RawBsonDocument;
import org.bson.codecs.DocumentCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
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

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowTemplateMakeIntegrationTest {

	private static final String INVALID = "invalid-workflow-template";

	private static final String NAME_IN_USE = "workflow-template-name-in-use";

	private static final String TOO_LARGE = "body-too-large";

	/// 10 MB, the largest template file.
	private static final int LARGEST_FILE_BYTES = 10_485_760;

	/// 5 MB, the largest body of a workflow and of the make of a workflow template.
	private static final int LARGEST_BODY_BYTES = 5_242_880;

	/// 16 MB, the largest document of MongoDB.
	private static final int LARGEST_DOCUMENT_BYTES = 16_777_216;

	/// The body of the only node of a workflow that the test makes.
	private static final String STORED_BODY = "nodes.request_1.request.body";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowTemplateMakeIntegrationTest.class, () -> dataDir);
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
	void makeGivesCreatedWithThePlacesInPlaceOfTheConnectorKeysWhenTheOwnerNamesOnlyTheSecondConnector() {
		LoggedInUser owner = aMember();
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);
		String tickets = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Tickets Prod");
		String objects = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Objects Prod");
		String workflow = makeWorkflow(owner, WorkflowFixture.withEachNodeType(tickets, objects));
		ObjectNode body = WorkflowTemplateRequests.body("Tickets to CMDB", workflow).put("description", "For each team.");
		body.putObject("connectors").put(objects, "cmdb");

		MvcTestResult make = WorkflowTemplateRequests.make(mvc, owner.sessionJwt(), body.toString());

		String key = WorkflowTemplateRequests.keyOf(make);
		assertThat(make).hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(make.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		assertThat(WorkflowRequests.fieldsOf(make)).isEqualTo(Map.of("key", key, "name", "Tickets to CMDB",
				"description", "For each team.", "owner", LoginRequests.usernameOf(mongo, owner), "access", "admin",
				"connectors",
				Map.of("connector_1", Map.of("invoker", "Connector Desk"), "cmdb", Map.of("invoker", "Connector Desk")),
				"globalVariables", List.of(), "draft",
				draftOf(WorkflowFixture.withEachNodeType("connector_1", "cmdb")), "warnings", List.of()));
		assertThat(make).bodyText().as("the full response").doesNotContain(tickets, objects, workflow);
	}

	@Test
	void makeKeepsTheWorkflowAsItIsWhenItMakesAWorkflowTemplate() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String workflow = makeWorkflow(owner, WorkflowFixture.withEachNodeType(connector));
		Document before = StoredWorkflows.workflow(mongo, workflow);

		WorkflowTemplateRequests.keyOf(make(owner, "Tickets to CMDB", workflow));

		assertThat(StoredWorkflows.workflow(mongo, workflow)).as("the stored workflow").isEqualTo(before);
	}

	/// The URL of the connector is a value of the connector, and the workflow has an ACL entry.
	@Test
	void makeKeepsNoSettingNoAclEntryAndNoDataOfTheConnectorWhenTheWorkflowHasEach() {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);
		String connector = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Secret Project Desk",
				Map.of("url", "https://secret-project.example.com"));
		ObjectNode withSettings = WorkflowFixture.withEachNodeType(connector);
		withSettings.set("settings", WorkflowFixture.withEachSetting().get("settings"));
		String workflow = makeWorkflow(owner, withSettings);
		shareWorkflow(owner, workflow, reader);

		WorkflowTemplateRequests.keyOf(make(owner, "Tickets to CMDB", workflow));

		Document stored = WorkflowTemplateRequests.onlyOneOf(mongo, owner);
		assertThat(stored).as("the stored workflow template").containsEntry("tenantId", TenantId.SELF_HOST.value())
			.containsEntry("acl", List.of());
		assertThat(stored.get("revision", Number.class).longValue()).as("the revision number").isEqualTo(1);
		assertThat(stored.toJson()).as("the stored workflow template")
			.doesNotContain(workflow, connector, invoker, reader.userId(), "Secret Project Desk",
					"secret-project.example.com", "maxDurationSeconds", "Europe/Berlin");
	}

	@Test
	void makeGivesNameInUseAndKeeps1WorkflowTemplateWhenTheOwnerHasTheNameAlsoInOtherCase() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());
		WorkflowTemplateRequests.keyOf(make(owner, "Tickets to CMDB", workflow));

		for (String name : List.of("Tickets to CMDB", "TICKETS TO CMDB", "tickets to cmdb")) {
			LoginRequests.assertProblem(make(owner, name, workflow), HttpStatus.CONFLICT, NAME_IN_USE);
		}
		assertThat(WorkflowTemplateRequests.countOf(mongo, owner)).as("the workflow templates of the owner").isEqualTo(1);
	}

	@Test
	void makeGivesCreatedWhenOnlyAWorkflowTemplateOfAnotherOwnerHasTheName() {
		LoggedInUser first = aMember();
		LoggedInUser second = aMember();
		WorkflowTemplateRequests
			.keyOf(make(first, "Tickets to CMDB", makeWorkflow(first, WorkflowFixture.withASequence())));

		MvcTestResult make = make(second, "Tickets to CMDB", makeWorkflow(second, WorkflowFixture.withASequence()));

		WorkflowTemplateRequests.keyOf(make);
		assertThat(WorkflowRequests.fieldsOf(make)).containsEntry("name", "Tickets to CMDB");
	}

	@Test
	void makeGivesAnotherWorkflowTemplateOfTheSameWorkflowWhenTheNameIsNew() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());

		String first = WorkflowTemplateRequests.keyOf(make(owner, "Tickets to CMDB", workflow));
		String second = WorkflowTemplateRequests.keyOf(make(owner, "Tickets to CMDB 2", workflow));

		assertThat(second).as("the template key of the second make").isNotEqualTo(first);
		assertThat(WorkflowTemplateRequests.countOf(mongo, owner)).as("the workflow templates of the owner").isEqualTo(2);
	}

	/// 2 makes at the same time can both see a free name, so only the database keeps the names unique.
	@Test
	void theDatabaseRefusesASecondWorkflowTemplateWhenItHasTheOwnerAndTheNameOfAStoredOne() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());
		WorkflowTemplateRequests.keyOf(make(owner, "Tickets to CMDB", workflow));
		Document copy = WorkflowTemplateRequests.onlyOneOf(mongo, owner);
		copy.put("_id", "copy-" + UUID.randomUUID());

		assertThatExceptionOfType(MongoWriteException.class)
			.isThrownBy(() -> mongo.getCollection(WorkflowTemplateRequests.COLLECTION).insertOne(copy))
			.satisfies(refusal -> assertThat(refusal.getError().getCategory()).isEqualTo(ErrorCategory.DUPLICATE_KEY));
	}

	/// The sender has `view` on the first 2 connectors, and on the invoker of the first and the last one.
	@Test
	void makeGivesTheInvokerOnlyWithViewOnTheConnectorAndOnItsInvokerWhenTheSenderHasOnlyViewOnTheWorkflow() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String visibleInvoker = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);
		String visible = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, visibleInvoker, "Visible");
		String withoutItsInvoker = makeFromTheStatusDesk(owner);
		String hidden = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, visibleInvoker, "Hidden");
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation(visible));
		nodes.put("getStatus_1", operation(withoutItsInvoker));
		nodes.put("getObjects_1", operation(hidden));
		String workflow = makeWorkflow(owner, WorkflowFixture.withNodes(nodes));
		shareWorkflow(owner, workflow, sender);
		ConnectorRequests.shareEach(mvc, mongo, owner, sender, "view", visible, withoutItsInvoker);
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), visibleInvoker, viewFor(sender)))
			.as("the share of the invoker")
			.hasStatusOk();

		MvcTestResult make = make(sender, "Tickets to CMDB", workflow);

		WorkflowTemplateRequests.keyOf(make);
		Map<String, Object> withoutInvoker = new LinkedHashMap<>();
		withoutInvoker.put("invoker", null);
		assertThat(WorkflowRequests.fieldsOf(make)).containsEntry("owner", LoginRequests.usernameOf(mongo, sender))
			.containsEntry("connectors", Map.of("connector_1", Map.of("invoker", "Connector Desk"), "connector_2",
					withoutInvoker, "connector_3", withoutInvoker))
			.containsEntry("warnings", List.of());
		assertThat(make).bodyText().as("the full response").doesNotContain(visible, withoutItsInvoker, hidden);
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender").isEqualTo(1);
		assertThat(WorkflowTemplateRequests.countOf(mongo, owner)).as("those of the owner of the workflow").isZero();
	}

	/// The empty loop gives a warning at each read of the workflow.
	@Test
	void makeGivesTheNameOfTheGlobalVariableAndNoWarningWhenTheSenderCannotUseTheGlobalVariable() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String name = GlobalVariableRequests.makeWithANewName(mvc, owner, "5");
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": { "limit": "{#global.NAME}", "again": "{#global.NAME}" } } }
				""".replace("NAME", name));
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#request_1.rs.body.$.result[*]}\" }");
		String workflow = makeWorkflow(owner, WorkflowFixture.withNodes(nodes));
		shareWorkflow(owner, workflow, sender);

		MvcTestResult make = make(sender, "Tickets to CMDB", workflow);

		WorkflowTemplateRequests.keyOf(make);
		assertThat(WorkflowRequests.fieldsOf(make)).containsEntry("globalVariables", List.of(name))
			.containsEntry("connectors", Map.of())
			.containsEntry("description", null)
			.containsEntry("warnings", List.of());
	}

	@Test
	void makeGivesTheResponseOfAnUnknownWorkflowAndKeepsNothingWhenTheSenderHasNoAccessToTheWorkflow() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());

		MvcTestResult withoutAccess = make(sender, "Tickets to CMDB", workflow);
		MvcTestResult ofAnUnknownKey = make(sender, "Tickets to CMDB", "no-such-workflow");

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, "workflow-not-found");
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, "workflow-not-found");
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender").isZero();
	}

	@Test
	void makeGivesAccessDeniedAndKeepsNothingWhenTheSenderWithViewHasNoRole() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());
		shareWorkflow(owner, workflow, sender);

		LoginRequests.assertProblem(make(sender, "Tickets to CMDB", workflow), HttpStatus.FORBIDDEN, "access-denied");
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender").isZero();
	}

	/// `CONNECTOR` is the key of the only connector of the workflow with the key `WORKFLOW`.
	@ParameterizedTest(name = "{1}: {2}")
	@MethodSource("incorrectBodies")
	void makeNamesTheFieldAndKeepsNothingWhenAFieldOfTheBodyIsIncorrect(String body, String path, String code) {
		LoggedInUser sender = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, sender);
		String workflow = makeWorkflow(sender, WorkflowFixture.withNode("getTickets_1", operation(connector)));

		MvcTestResult make = WorkflowTemplateRequests.make(mvc, sender.sessionJwt(),
				body.replace("CONNECTOR", connector).replace("WORKFLOW", workflow));

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(errorsOf(make)).extracting(error -> error.get("path"), error -> error.get("code"))
			.containsExactly(tuple(path.replace("CONNECTOR", connector), code));
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender").isZero();
	}

	static Stream<Arguments> incorrectBodies() {
		String withAPlace = "{ \"name\": \"Tickets\", \"workflow\": \"WORKFLOW\", \"connectors\": { \"%s\": \"%s\" } }";
		return Stream.of(arguments("{ \"workflow\": \"WORKFLOW\" }", "/name", "missing-field"),
				arguments("{ \"name\": \"Tickets\" }", "/workflow", "missing-field"),
				arguments("{ \"name\": \"\", \"workflow\": \"WORKFLOW\" }", "/name", "outside-limits"),
				arguments("{ \"name\": \"" + "n".repeat(101) + "\", \"workflow\": \"WORKFLOW\" }", "/name",
						"outside-limits"),
				arguments("{ \"name\": \"Tickets\\u0007\", \"workflow\": \"WORKFLOW\" }", "/name", "control-character"),
				arguments("{ \"name\": \"Tickets\", \"workflow\": \"WORKFLOW\", \"description\": \"" + "d".repeat(1_001)
						+ "\" }", "/description", "outside-limits"),
				arguments("{ \"name\": \"Tickets\", \"workflow\": 5 }", "/workflow", "wrong-type"),
				arguments("{ \"name\": \"Tickets\", \"workflow\": \"WORKFLOW\", \"settings\": {} }", "/settings",
						"unknown-field"),
				arguments(withAPlace.formatted("CONNECTOR", "ticket system"), "/connectors/CONNECTOR",
						"invalid-place-name"),
				arguments(withAPlace.formatted("CONNECTOR", "1_ticketSystem"), "/connectors/CONNECTOR",
						"invalid-place-name"),
				arguments(withAPlace.formatted("CONNECTOR", "p".repeat(101)), "/connectors/CONNECTOR",
						"invalid-place-name"),
				arguments(withAPlace.formatted("no-such-connector", "ticketSystem"), "/connectors/no-such-connector",
						"unknown-connector"));
	}

	@Test
	void makeGivesPlaceRepeatedAndKeepsNothingWhen2ConnectorsHaveTheSameName() {
		LoggedInUser sender = aMember();
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, sender);
		String first = ConnectorRequests.makeFromTheConnectorDesk(mvc, sender, invoker, "First");
		String second = ConnectorRequests.makeFromTheConnectorDesk(mvc, sender, invoker, "Second");
		ObjectNode body = WorkflowTemplateRequests.body("Tickets to CMDB",
				makeWorkflow(sender, WorkflowFixture.withEachNodeType(first, second)));
		body.putObject("connectors").put(first, "ticketSystem").put(second, "ticketSystem");

		MvcTestResult make = WorkflowTemplateRequests.make(mvc, sender.sessionJwt(), body.toString());

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(errorsOf(make)).isNotEmpty()
			.allSatisfy(error -> assertThat(error).containsEntry("code", "place-repeated"))
			.extracting(error -> error.get("path"))
			.isSubsetOf("/connectors/" + first, "/connectors/" + second);
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender").isZero();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[]", "workflow", "{ \"name\": \"Tickets\", \"name\": \"Tickets\", \"workflow\": \"a\" }" })
	void makeGivesInvalidBodyWhenTheBodyRepeatsAKeyOrIsNoJsonObject(String body) {
		LoginRequests.assertProblem(WorkflowTemplateRequests.make(mvc, aMember().sessionJwt(), body),
				HttpStatus.BAD_REQUEST, "invalid-workflow-body");
	}

	@Test
	void makeGivesStatus415AndKeepsNothingWhenTheMediaTypeIsNotJson() {
		LoggedInUser sender = aMember();
		String body = WorkflowTemplateRequests
			.body("Tickets to CMDB", makeWorkflow(sender, WorkflowFixture.withASequence()))
			.toString();

		LoginRequests.assertProblem(WorkflowTemplateRequests.make(mvc, sender.sessionJwt(), "text/plain", body),
				HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender").isZero();
	}

	/// No save keeps such a workflow, but a rule of a later version can refuse a workflow of today.
	@Test
	void makeNamesEachErrorWithoutAValueAndKeepsNothingWhenTheStoredWorkflowBreaks2Rules() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());
		String value = "Value-" + UUID.randomUUID();
		StoredWorkflows.removeField(mongo, workflow, "nodes.getTickets_1.url");
		StoredWorkflows.setField(mongo, workflow, "nodes.notify_1.colour", value);

		MvcTestResult make = make(owner, "Tickets to CMDB", workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(errorsOf(make))
			.extracting(error -> error.get("alias"), error -> error.get("path"), error -> error.get("code"))
			.containsExactlyInAnyOrder(tuple("getTickets_1", "/draft/nodes/getTickets_1/url", "missing-field"),
					tuple("notify_1", "/draft/nodes/notify_1/colour", "unknown-field"));
		assertThat(make).bodyText().doesNotContain(value);
		assertThat(WorkflowTemplateRequests.countOf(mongo, owner)).as("the workflow templates of the owner").isZero();
	}

	/// Spaces after the JSON object fill the body. MockMvc adds no `Content-Length` to a request with
	/// `Transfer-Encoding`, so core knows the size of such a body only after the read.
	@ParameterizedTest(name = "with the header {0}")
	@ValueSource(strings = { HttpHeaders.CONTENT_LENGTH, HttpHeaders.TRANSFER_ENCODING })
	void makeGivesStatus413AndKeepsNothingWhenTheBodyIsOneByteLargerThan5Mb(String header) {
		LoggedInUser sender = aMember();
		String json = WorkflowTemplateRequests
			.body("Tickets to CMDB", makeWorkflow(sender, WorkflowFixture.withASequence()))
			.toString();
		String largest = json + " ".repeat(LARGEST_BODY_BYTES - json.length());

		MvcTestResult tooLarge = makeWithHeader(sender, header, largest + " ");

		LoginRequests.assertProblem(tooLarge, HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender").isZero();
		WorkflowTemplateRequests.keyOf(makeWithHeader(sender, header, largest));
	}

	@Test
	void makeGivesCreatedWhenTheWorkflowHasTheLargestBody() {
		LoggedInUser owner = aMember();
		String workflow = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.ofSize(LARGEST_BODY_BYTES)));

		WorkflowTemplateRequests.keyOf(make(owner, "Tickets to CMDB", workflow));
	}

	/// All parts of the template file without the text need less than 2,000 bytes.
	@Test
	void makeGivesStatus413OnlyWhenTheTemplateFileIsLargerThan10Mb() {
		LoggedInUser owner = aMember();
		String below = makeWorkflow(owner, withABody("Below"));
		String above = makeWorkflow(owner, withABody("Above"));
		StoredWorkflows.setField(mongo, below, STORED_BODY, "x".repeat(LARGEST_FILE_BYTES - 2_000));
		StoredWorkflows.setField(mongo, above, STORED_BODY, "x".repeat(LARGEST_FILE_BYTES));

		MvcTestResult ofTheSmaller = make(owner, "Below", below);
		MvcTestResult ofTheLarger = make(owner, "Above", above);

		WorkflowTemplateRequests.keyOf(ofTheSmaller);
		LoginRequests.assertProblem(ofTheLarger, HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
		assertThat(WorkflowTemplateRequests.countOf(mongo, owner)).as("the workflow templates of the owner").isEqualTo(1);
	}

	/// The stored workflow leaves 1,000 bytes of its document free, and the description needs 3,000 bytes. The JSON text
	/// of the draft is smaller than 4 MB, because the database also writes the index of each number of a list.
	@Test
	void makeGivesStatus413AndKeepsNothingWhenOnlyTheDocumentIsTooLargeForTheDatabase() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, withABody("Large"));
		Document stored = StoredWorkflows.workflow(mongo, workflow);
		Document content = new Document("numbers", Collections.nCopies(1_300_000, 1)).append("fill", "");
		stored.get("nodes", Document.class).get("request_1", Document.class).get("request", Document.class)
			.put("body", content);
		int bytes = new RawBsonDocument(stored, new DocumentCodec()).getByteLength();
		content.put("fill", "x".repeat(LARGEST_DOCUMENT_BYTES - 1_000 - bytes));
		mongo.getCollection(StoredWorkflows.COLLECTION).deleteOne(new Document("_id", workflow));
		mongo.getCollection(StoredWorkflows.COLLECTION).insertOne(stored);
		String body = WorkflowTemplateRequests.body("Tickets to CMDB", workflow)
			.put("description", "\u20ac".repeat(1_000))
			.toString();

		MvcTestResult make = WorkflowTemplateRequests.make(mvc, owner.sessionJwt(), body);

		LoginRequests.assertProblem(make, HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
		assertThat(WorkflowTemplateRequests.countOf(mongo, owner)).as("the workflow templates of the owner").isZero();
	}

	/// The same request passes after the unlock, so only the lock refuses it.
	@Test
	void makeGivesAccessDeniedAndKeepsNothingWhenTheSenderIsLocked() {
		LoggedInUser sender = aMember();
		String workflow = makeWorkflow(sender, WorkflowFixture.withASequence());
		UserRequests.changeAsTheDefaultAdmin(mvc, sender, "{\"locked\": true}");

		MvcTestResult whileLocked = make(sender, "Tickets to CMDB", workflow);

		LoginRequests.assertProblem(whileLocked, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender").isZero();
		UserRequests.changeAsTheDefaultAdmin(mvc, sender, "{\"locked\": false}");
		WorkflowTemplateRequests.keyOf(make(sender, "Tickets to CMDB", workflow));
	}

	/// A delete of the owner moves its workflow, so the deleted sender is a tenant admin.
	@Test
	void makeGivesStatus401WithoutABodyAndKeepsNothingWhenTheSenderWasDeleted() {
		String workflow = makeWorkflow(aMember(), WorkflowFixture.withASequence());
		LoggedInUser sender = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		UserRequests.deleteAsTheDefaultAdmin(mvc, sender);

		MvcTestResult make = make(sender, "Tickets to CMDB", workflow);

		LoginRequests.assertUnauthorized(make);
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender").isZero();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private String makeWorkflow(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	private MvcTestResult make(LoggedInUser sender, String name, String workflow) {
		return WorkflowTemplateRequests.make(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.body(name, workflow).toString());
	}

	private MvcTestResult makeWithHeader(LoggedInUser sender, String header, String body) {
		return mvc.post()
			.uri(WorkflowTemplateRequests.PATH)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sender.sessionJwt())
			.header(header, HttpHeaders.CONTENT_LENGTH.equals(header) ? body.length() : "chunked")
			.contentType(MediaType.APPLICATION_JSON)
			.content(body)
			.exchange();
	}

	private void shareWorkflow(LoggedInUser owner, String workflow, LoggedInUser user) {
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, viewFor(user)))
			.as("the share of the workflow")
			.hasStatusOk();
	}

	private String viewFor(LoggedInUser user) {
		return InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), "view");
	}

	private String makeFromTheStatusDesk(LoggedInUser owner) {
		String invoker = InvokerChanges.upload(mvc, owner, "status-desk.xml",
				InvokerFiles.statusDesk("{url}/status", true, ""));
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Status Prod", invoker,
					Map.of("url", "https://status.example.com", "apiKey", "Key-" + UUID.randomUUID()))
			.toString()));
	}

	private static String operation(String connector) {
		return """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/tickets" }
				""".formatted(connector);
	}

	/// The test replaces the body of the request in the database.
	private static ObjectNode withABody(String name) {
		return WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": "a" } }
				""").put("name", name);
	}

	private static Object draftOf(ObjectNode workflow) {
		return WorkflowRequests.fieldsOf(workflow.toString()).get("draft");
	}

	private static List<Map<String, Object>> errorsOf(MvcTestResult response) {
		return JsonPath.read(LoginRequests.bodyOf(response), "$.errors");
	}

}
