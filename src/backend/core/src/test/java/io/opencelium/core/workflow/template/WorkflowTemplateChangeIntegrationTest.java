package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OtherWrite;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@MongoIntegrationTest
@AutoConfigureMockMvc
@Import(StepBeforeTheBody.class)
class WorkflowTemplateChangeIntegrationTest {

	private static final String INVALID = "invalid-workflow-template";

	private static final String NOT_FOUND = "workflow-template-not-found";

	private static final String NAME_IN_USE = "workflow-template-name-in-use";

	private static final String REVISION_MISMATCH = "revision-mismatch";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String NAME = "Tickets to CMDB";

	private static final String NEW_NAME = "{\"name\": \"Tickets Berlin\"}";

	private static final String LOCK = "{\"locked\": true}";

	private static final String UNLOCK = "{\"locked\": false}";

	private static final String NO_ADMIN_ROLE = "{\"roles\": [\"MEMBER\"]}";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowTemplateChangeIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@MockitoSpyBean
	TenantDocuments documents;

	@Autowired
	TokenSignature signature;

	@Autowired
	StepBeforeTheBody body;

	@AfterEach
	void removeTheStep() {
		body.clear();
	}

	@Test
	void changeGivesTheReadFormWithTheNewNameAndTheNextEtagWhenTheOwnerChangesTheName() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String workflow = makeWorkflow(owner, WorkflowFixture.withEachNodeType(connector));
		String key = makeTemplate(owner, WorkflowTemplateRequests.body(NAME, workflow).put("description", "Each day."));
		Map<String, Object> before = readBy(owner, key, FIRST_ETAG);
		Document storedBefore = WorkflowTemplateRequests.stored(mongo, key);
		Document workflowBefore = StoredWorkflows.workflow(mongo, workflow);

		MvcTestResult change = change(owner, key, FIRST_ETAG, NEW_NAME);

		assertThat(change).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag")
			.containsExactly(SECOND_ETAG);
		assertThat(WorkflowRequests.fieldsOf(change)).as("the response").isEqualTo(with(before, "name", "Tickets Berlin"));
		assertThat(readBy(owner, key, SECOND_ETAG)).as("the read after the change")
			.isEqualTo(with(before, "name", "Tickets Berlin"));
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template")
			.isEqualTo(new Document(storedBefore).append("name", "Tickets Berlin")
				.append("nameKey", "tickets berlin")
				.append("revision", 2L));
		assertThat(StoredWorkflows.workflow(mongo, workflow)).as("the workflow").isEqualTo(workflowBefore);
	}

	@Test
	void changeKeepsTheOtherFieldWhenTheBodyHasOnly1Field() {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);

		MvcTestResult ofTheDescription = change(owner, key, FIRST_ETAG, "{\"description\": \"Each night.\"}");
		MvcTestResult ofTheName = change(owner, key, SECOND_ETAG, NEW_NAME);

		assertThat(ofTheDescription).as("the change of the description").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(ofTheDescription)).containsEntry("name", NAME)
			.containsEntry("description", "Each night.");
		assertThat(ofTheName).as("the change of the name").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(ofTheName)).containsEntry("name", "Tickets Berlin")
			.containsEntry("description", "Each night.");
	}

	@Test
	void changeKeepsBothFieldsWhenTheBodyHasTheNameAndTheDescription() {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);

		MvcTestResult change = change(owner, key, FIRST_ETAG,
				"{\"name\": \"Tickets Berlin\", \"description\": \"Each night.\"}");

		assertThat(change).hasStatusOk();
		assertThat(readBy(owner, key, SECOND_ETAG)).containsEntry("name", "Tickets Berlin")
			.containsEntry("description", "Each night.");
	}

	@Test
	void changeRemovesTheDescriptionWhenTheBodyGivesNullForIt() {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, WorkflowTemplateRequests
			.body(NAME, makeWorkflow(owner, WorkflowFixture.withASequence()))
			.put("description", "Each day."));
		Map<String, Object> before = readBy(owner, key, FIRST_ETAG);
		assertThat(before).as("the read before the change").containsEntry("description", "Each day.");

		MvcTestResult change = change(owner, key, FIRST_ETAG, "{\"description\": null}");

		assertThat(change).hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(change)).as("the response").isEqualTo(with(before, "description", null));
		assertThat(readBy(owner, key, SECOND_ETAG)).as("the read after the change")
			.isEqualTo(with(before, "description", null));
	}

	@Test
	void changeKeepsEachFieldAndGivesTheNextEtagWhenTheBodyHasNoField() {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, WorkflowTemplateRequests
			.body(NAME, makeWorkflow(owner, WorkflowFixture.withASequence()))
			.put("description", "Each day."));
		Map<String, Object> before = readBy(owner, key, FIRST_ETAG);

		MvcTestResult change = change(owner, key, FIRST_ETAG, "{}");

		assertThat(change).hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag")
			.containsExactly(SECOND_ETAG);
		assertThat(WorkflowRequests.fieldsOf(change)).as("the response").isEqualTo(before);
		assertThat(readBy(owner, key, SECOND_ETAG)).as("the read after the change").isEqualTo(before);
	}

	@Test
	void changeNamesTheTypedCredentialInTheWarningsWhenANodeHasOne() {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, WorkflowTemplateRequests.body(NAME,
				makeWorkflow(owner, WorkflowFixture.withNode("request_1", """
						{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets",
						  "request": { "header": { "X-Api-Key": "%s" } } }
						""".formatted("Typed-" + UUID.randomUUID())))));

		MvcTestResult change = change(owner, key, FIRST_ETAG, NEW_NAME);

		assertThat(change).hasStatusOk();
		assertThat(JsonPath.<List<Map<String, Object>>>read(LoginRequests.bodyOf(change), "$.warnings"))
			.extracting(warning -> warning.get("alias"), warning -> warning.get("path"), warning -> warning.get("code"))
			.containsExactly(tuple("request_1", "/draft/nodes/request_1/request/header/X-Api-Key",
					"possible-credential"));
	}

	@Test
	void changeGivesRevisionMismatchAndKeepsTheFirstChangeWhenTheRevisionNumberIsOld() {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);
		assertThat(change(owner, key, FIRST_ETAG, NEW_NAME)).as("the first change").hasStatusOk();
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		MvcTestResult second = change(owner, key, FIRST_ETAG, "{\"name\": \"Tickets Hamburg\"}");

		LoginRequests.assertProblem(second, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
		assertThat(change(owner, key, SECOND_ETAG, "{\"name\": \"Tickets Hamburg\"}"))
			.as("the change with the current revision number")
			.hasStatusOk();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("refusedBodies")
	void changeGivesRevisionMismatchWhenTheRevisionNumberIsOldAndCoreRefusesTheBody(String form, String mediaType,
			String request) {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);
		assertThat(change(owner, key, FIRST_ETAG, NEW_NAME)).as("the first change").hasStatusOk();
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		MvcTestResult change = WorkflowTemplateRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, mediaType,
				request);

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("refusedBodies")
	void changeGivesNotFoundWhenTheSenderHasNoAccessAndCoreRefusesTheBody(String form, String mediaType,
			String request) {
		String key = makeTemplate(aMember(), NAME);
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		MvcTestResult change = WorkflowTemplateRequests.change(mvc, aMember().sessionJwt(), key, FIRST_ETAG, mediaType,
				request);

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	static Stream<Arguments> refusedBodies() {
		return Stream.of(
				arguments("a field outside the change", MediaType.APPLICATION_JSON_VALUE, "{ \"draft\": {} }"),
				arguments("a body that is no JSON object", MediaType.APPLICATION_JSON_VALUE, "[]"),
				arguments("another media type", MediaType.TEXT_PLAIN_VALUE, NEW_NAME));
	}

	@Test
	void changeGivesRevisionRequiredAndKeepsNothingWhenTheRequestHasNoIfMatch() {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		MvcTestResult change = change(owner, key, null, NEW_NAME);

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_REQUIRED, "revision-required");
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	@ParameterizedTest(name = "{1}: {2}")
	@MethodSource("incorrectBodies")
	void changeNamesTheFieldAndKeepsNothingWhenAFieldOfTheBodyIsIncorrect(String request, String path, String code) {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		MvcTestResult change = change(owner, key, FIRST_ETAG, request);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(errorsOf(change)).extracting(error -> error.get("path"), error -> error.get("code"))
			.containsExactly(tuple(path, code));
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	static Stream<Arguments> incorrectBodies() {
		return Stream.of(
				arguments("{ \"draft\": { \"nodes\": {}, \"order\": [], \"layout\": {} } }", "/draft", "unknown-field"),
				arguments("{ \"name\": \"Tickets Berlin\", \"draft\": {} }", "/draft", "unknown-field"),
				arguments("{ \"name\": \"Tickets Berlin\", \"connectors\": {} }", "/connectors", "unknown-field"),
				arguments("{ \"name\": \"Tickets Berlin\", \"owner\": \"anna\" }", "/owner", "unknown-field"),
				arguments("{ \"name\": \"\" }", "/name", "outside-limits"),
				arguments("{ \"name\": \"" + "n".repeat(101) + "\" }", "/name", "outside-limits"),
				arguments("{ \"name\": \"Tickets\\u0007\" }", "/name", "control-character"),
				arguments("{ \"name\": 5 }", "/name", "wrong-type"),
				arguments("{ \"description\": \"" + "d".repeat(1_001) + "\" }", "/description", "outside-limits"),
				arguments("{ \"description\": 5 }", "/description", "wrong-type"));
	}

	@Test
	void changeNamesTheNameAndKeepsNothingWhenTheNameIsNull() {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		MvcTestResult change = change(owner, key, FIRST_ETAG, "{\"name\": null}");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(errorsOf(change)).extracting(error -> error.get("path")).containsExactly("/name");
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "Tickets Berlin", "TICKETS berlin" })
	void changeGivesNameInUseAndKeepsNothingWhenTheOwnerHasTheNameAlsoInOtherCase(String name) {
		LoggedInUser owner = aMember();
		makeTemplate(owner, "Tickets Berlin");
		String key = makeTemplate(owner, NAME);
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		MvcTestResult change = change(owner, key, FIRST_ETAG, "{\"name\": \"" + name + "\"}");

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, NAME_IN_USE);
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	@Test
	void changeGivesTheNameInTheNewCaseWhenOnlyItsCaseIsNew() {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);

		MvcTestResult change = change(owner, key, FIRST_ETAG, "{\"name\": \"TICKETS to cmdb\"}");

		assertThat(change).hasStatusOk();
		assertThat(readBy(owner, key, SECOND_ETAG)).containsEntry("name", "TICKETS to cmdb");
	}

	@Test
	void changeKeepsTheNameWhenOnlyAWorkflowTemplateOfAnotherOwnerHasIt() {
		LoggedInUser owner = aMember();
		makeTemplate(aMember(), "Tickets Berlin");
		String key = makeTemplate(owner, NAME);

		assertThat(change(owner, key, FIRST_ETAG, NEW_NAME)).hasStatusOk();
	}

	/// The names of the owner count, and not the names of the sender.
	@Test
	void changeKeepsTheOwnerAndComparesTheNamesOfTheOwnerWhenTheTenantAdminChanges() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		makeTemplate(admin, "Tickets Berlin");
		makeTemplate(owner, "Tickets Hamburg");
		String key = makeTemplate(owner, NAME);

		MvcTestResult toANameOfTheOwner = change(admin, key, FIRST_ETAG, "{\"name\": \"Tickets Hamburg\"}");
		MvcTestResult toANameOfTheAdmin = change(admin, key, FIRST_ETAG, NEW_NAME);

		LoginRequests.assertProblem(toANameOfTheOwner, HttpStatus.CONFLICT, NAME_IN_USE);
		assertThat(toANameOfTheAdmin).hasStatusOk();
		assertThat(readBy(owner, key, SECOND_ETAG)).containsEntry("name", "Tickets Berlin")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, owner));
	}

	/// The sender has `admin` on the workflow. The test removes the workflow template before the second request, so that
	/// the 2 responses for 1 key can be equal.
	@ParameterizedTest(name = "If-Match: {0}")
	@ValueSource(strings = { "none", "\"1\"", "\"7\"" })
	void changeGivesTheResponseOfAnUnknownKeyWhenTheSenderHasNoAccess(String header) {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String ifMatch = header.equals("none") ? null : header;
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, other), "admin")))
			.as("the share of the workflow")
			.hasStatusOk();
		String key = makeTemplate(owner, WorkflowTemplateRequests.body(NAME, workflow));
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		MvcTestResult withoutAccess = change(other, key, ifMatch, NEW_NAME);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
		mongo.getCollection(WorkflowTemplateRequests.COLLECTION).deleteOne(new Document("_id", key));
		MvcTestResult ofAnUnknownKey = change(other, key, ifMatch, NEW_NAME);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	/// The self-host mode has only 1 tenant, so the test moves the stored workflow template to another one.
	@Test
	void changeGivesNotFoundToTheOwnerAndTheTenantAdminWhenTheWorkflowTemplateBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);
		WorkflowTemplateRequests.setField(mongo, key, "tenantId", "another-tenant");
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		LoginRequests.assertProblem(change(owner, key, FIRST_ETAG, NEW_NAME), HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(change(anAdmin(), key, FIRST_ETAG, NEW_NAME), HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	@Test
	void changeNeedsNoRoleWhenTheOwnerChanges() {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);
		String withoutARole = SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, owner.userId(), Set.of());

		MvcTestResult change = WorkflowTemplateRequests.change(mvc, withoutARole, key, FIRST_ETAG, NEW_NAME);

		assertThat(change).hasStatusOk();
	}

	/// The same request passes after the unlock, so only the lock refuses it.
	@ParameterizedTest
	@EnumSource
	void changeGivesAccessDeniedAndKeepsNothingWhenTheSenderIsLocked(Sender by) {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);
		LoggedInUser sender = by == Sender.OWNER ? owner : anAdmin();
		Document before = WorkflowTemplateRequests.stored(mongo, key);
		UserRequests.changeAsTheDefaultAdmin(mvc, sender, LOCK);

		MvcTestResult whileLocked = change(sender, key, FIRST_ETAG, NEW_NAME);

		LoginRequests.assertProblem(whileLocked, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
		UserRequests.changeAsTheDefaultAdmin(mvc, sender, UNLOCK);
		assertThat(change(sender, key, FIRST_ETAG, NEW_NAME)).as("the change after the unlock").hasStatusOk();
	}

	@ParameterizedTest
	@EnumSource
	void changeGivesAccessDeniedAndKeepsNothingWhenTheSenderIsLockedWhileTheBodyArrives(Sender by) {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);
		LoggedInUser sender = by == Sender.OWNER ? owner : anAdmin();
		Document before = WorkflowTemplateRequests.stored(mongo, key);
		body.set(() -> UserRequests.changeAsTheDefaultAdmin(mvc, sender, LOCK));

		MvcTestResult change = change(sender, key, FIRST_ETAG, NEW_NAME);

		assertThat(body.isWaiting()).as("the lock still waits for the body").isFalse();
		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	/// A delete of the owner moves its workflow template, so the deleted sender is a tenant admin.
	@Test
	void changeGivesStatus401WithoutABodyAndKeepsNothingWhenTheSenderWasDeleted() {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);
		LoggedInUser sender = anAdmin();
		Document before = WorkflowTemplateRequests.stored(mongo, key);
		UserRequests.deleteAsTheDefaultAdmin(mvc, sender);

		MvcTestResult change = change(sender, key, FIRST_ETAG, NEW_NAME);

		LoginRequests.assertUnauthorized(change);
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
		assertThat(change(owner, key, FIRST_ETAG, NEW_NAME)).as("the change of the owner").hasStatusOk();
	}

	@Test
	void changeGivesAccessDeniedAndKeepsNothingWhenOnlyTheSessionJwtMakesTheSenderATenantAdmin() {
		String key = makeTemplate(aMember(), NAME);
		LoggedInUser formerAdmin = anAdmin();
		Document before = WorkflowTemplateRequests.stored(mongo, key);
		UserRequests.changeAsTheDefaultAdmin(mvc, formerAdmin, NO_ADMIN_ROLE);

		MvcTestResult change = change(formerAdmin, key, FIRST_ETAG, NEW_NAME);

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	@Test
	void changeKeepsTheNewNameWhenTheOwnerLostTheAdminRole() {
		LoggedInUser owner = anAdmin();
		String key = makeTemplate(owner, NAME);
		UserRequests.changeAsTheDefaultAdmin(mvc, owner, NO_ADMIN_ROLE);

		assertThat(change(owner, key, FIRST_ETAG, NEW_NAME)).hasStatusOk();
	}

	/// Core handles 1 workflow request of a user at a time, so the other change comes from another user.
	@Test
	void changeGivesRevisionMismatchAndKeepsTheOtherChangeWhenItCameDirectlyBeforeTheWrite() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		String key = makeTemplate(owner, NAME);
		AtomicBoolean done = OtherWrite.beforeTheChange(documents, WorkflowTemplateDocument.class,
				() -> assertThat(change(admin, key, FIRST_ETAG, "{\"name\": \"Tickets Hamburg\"}")).as("the other change")
					.hasStatusOk());

		MvcTestResult change = change(owner, key, FIRST_ETAG, NEW_NAME);

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		assertThat(done).as("the other change came").isTrue();
		assertThat(readBy(owner, key, SECOND_ETAG)).containsEntry("name", "Tickets Hamburg");
	}

	@Test
	void changeGivesNotFoundAndKeepsNothingWhenTheSenderLostTheAccessDirectlyBeforeTheWrite() {
		LoggedInUser owner = aMember();
		LoggedInUser newOwner = aMember();
		String key = makeTemplate(owner, NAME);
		AtomicBoolean done = OtherWrite.beforeTheChange(documents, WorkflowTemplateDocument.class,
				() -> WorkflowTemplateRequests.setField(mongo, key, "owner", newOwner.userId()));

		MvcTestResult change = change(owner, key, FIRST_ETAG, NEW_NAME);

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(done).as("the new owner came").isTrue();
		assertThat(readBy(newOwner, key, FIRST_ETAG)).containsEntry("name", NAME);
	}

	/// Core handles 1 workflow request of a user at a time, so the other change comes from another user.
	@Test
	void changeGivesNameInUseAndKeepsNothingWhenAnotherOneOfTheOwnerGotTheNameDirectlyBeforeTheWrite() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		String other = makeTemplate(owner, "Tickets Hamburg");
		String key = makeTemplate(owner, NAME);
		AtomicBoolean done = OtherWrite.beforeTheChange(documents, WorkflowTemplateDocument.class,
				() -> assertThat(change(admin, other, FIRST_ETAG, NEW_NAME)).as("the other change").hasStatusOk());

		MvcTestResult change = change(owner, key, FIRST_ETAG, NEW_NAME);

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, NAME_IN_USE);
		assertThat(done).as("the other change came").isTrue();
		assertThat(readBy(owner, key, FIRST_ETAG)).containsEntry("name", NAME);
	}

	@Test
	void changeKeepsTheNameOfTheGlobalVariableWhenTheGlobalVariableGotAnotherNameAndWasDeleted() {
		LoggedInUser owner = aMember();
		String name = GlobalVariableRequests.aName();
		String variable = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "5").toString()));
		String workflow = makeWorkflow(owner, WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": { "limit": "{#global.%s}" } } }
				""".formatted(name)));
		String key = makeTemplate(owner, WorkflowTemplateRequests.body(NAME, workflow));
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), workflow)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult rename = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable, FIRST_ETAG,
				"{\"name\": \"" + GlobalVariableRequests.aName() + "\"}");
		MvcTestResult delete = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable);
		MvcTestResult change = change(owner, key, FIRST_ETAG, NEW_NAME);

		assertThat(rename).as("the new name of the global variable").hasStatusOk();
		assertThat(delete).as("the delete of the global variable").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(change).as("the change of the workflow template").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(change)).containsEntry("globalVariables", List.of(name));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	private String makeWorkflow(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	private String makeTemplate(LoggedInUser owner, String name) {
		return WorkflowTemplateRequests.makeWithName(mvc, owner, name);
	}

	private String makeTemplate(LoggedInUser owner, ObjectNode request) {
		return WorkflowTemplateRequests
			.keyOf(WorkflowTemplateRequests.make(mvc, owner.sessionJwt(), request.toString()));
	}

	private MvcTestResult change(LoggedInUser sender, String key, @Nullable String ifMatch, String request) {
		return WorkflowTemplateRequests.change(mvc, sender.sessionJwt(), key, ifMatch, request);
	}

	private Map<String, Object> readBy(LoggedInUser user, String key, String etag) {
		MvcTestResult read = WorkflowTemplateRequests.read(mvc, user.sessionJwt(), key);
		assertThat(read).as("the read of the workflow template").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly(etag);
		return WorkflowRequests.fieldsOf(read);
	}

	private static Map<String, Object> with(Map<String, Object> fields, String field, @Nullable Object value) {
		Map<String, Object> changed = new LinkedHashMap<>(fields);
		changed.put(field, value);
		return changed;
	}

	private static List<Map<String, Object>> errorsOf(MvcTestResult response) {
		return JsonPath.read(LoginRequests.bodyOf(response), "$.errors");
	}

	enum Sender {

		OWNER, TENANT_ADMIN

	}

}
