package io.opencelium.core.workflow.edit;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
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
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.StoredGlobalVariables.everyoneEntry;
import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The owner or the tenant admin changes parts of a workflow with {@code PATCH /api/workflows/{key}}, a JSON Patch (RFC
 * 6902) with the media type {@code application/json-patch+json}, and the header {@code If-Match} with the revision
 * number of a read. The response has the status code 200, the next revision number in the header {@code ETag}, and the
 * read form. Core applies each operation or none, and then examines the full workflow as for a {@code PUT}. The status
 * codes come in this order:
 * <ol>
 * <li>404 and {@code workflow-not-found} for a workflow key that no workflow has, and the same response for a workflow
 * without access for the sender.</li>
 * <li>428 and {@code revision-required} without {@code If-Match}, and 412 and {@code revision-mismatch} for another
 * revision number than the stored one.</li>
 * <li>415 for another media type, also for {@code application/json}, 413 for a body larger than 5 MB, where 1 MB is
 * 1,048,576 bytes, and 400 and {@code invalid-patch-body} for a body that is not 1 JSON array or that repeats a key in
 * an object.</li>
 * <li>400 and {@code invalid-patch} for more than 1,000 operations and for an incorrect operation, and then 409 and
 * {@code patch-failed} for an operation that does not agree with the workflow. The field {@code operation} is the index
 * of the operation, from 0; for more than 1,000 operations, it is 1000. An old revision number gets 412 before this 409,
 * also when the workflow changes while the body arrives.</li>
 * <li>400 and {@code invalid-workflow} for a patched workflow with an error, and then 413 for one that is too large for
 * the database. The 413 for a patched workflow with a JSON text larger than 5 MB can come before this 400.</li>
 * <li>409 and {@code workflow-name-in-use} for the name of another workflow of the owner.</li>
 * </ol>
 * No log line holds a value of a node. The OpenCelium users of the tests have the role {@code MEMBER}. The exceptions
 * are the tenant admins and 1 session JWT without a role.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@Import(StepBeforeTheBody.class)
@ExtendWith(OutputCaptureExtension.class)
class WorkflowPatchIntegrationTest {

	/** The largest body: 5 MB. */
	private static final int LIMIT_BYTES = 5_242_880;

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String NOT_FOUND = "workflow-not-found";

	private static final String REVISION_MISMATCH = "revision-mismatch";

	private static final String INVALID_PATCH_BODY = "invalid-patch-body";

	private static final String INVALID_PATCH = "invalid-patch";

	private static final String PATCH_FAILED = "patch-failed";

	private static final String INVALID_WORKFLOW = "invalid-workflow";

	/** A key in the form of a workflow key that no workflow has. */
	private static final String UNKNOWN_KEY = "AAAAAAAAAAAAAAAAAAAAAA";

	/** A raw request with only its necessary fields. */
	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	/** A correct patch of each workflow. */
	private static final String NEW_NAME = """
			[ { "op": "replace", "path": "/name", "value": "Sync orders" } ]
			""";

	/** A patch that fails for a workflow with a description. */
	private static final String NEW_NAME_WITHOUT_A_DESCRIPTION = """
			[ { "op": "test", "path": "/description", "value": null },
			  { "op": "replace", "path": "/name", "value": "Sync orders" } ]
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowPatchIntegrationTest.class, () -> dataDir);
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

	@Autowired
	StepBeforeTheBody lateBody;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	/** The configured level of each log that a test changed; {@code null} for a log without a level of its own. */
	private final Map<String, LogLevel> levelsBefore = new LinkedHashMap<>();

	/** A log level belongs to the JVM, and a step waits for the next body, so neither must stay for the next test. */
	@AfterEach
	void logAsBeforeAndRemoveTheStep() {
		levelsBefore.forEach(logging::setLogLevel);
		lateBody.clear();
	}

	@Test
	void patchChangesOnlyThePartOfItsPathAndGivesTheReadFormWithTheNextEtagWhenTheOwnerReplacesOneValue() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = WorkflowFixture.withEachNodeType(ConnectorRequests.makeWithANewInvoker(mvc, owner));
		String key = make(owner, workflow);
		StoredWorkflows.setField(mongo, key, "acl", List.of(everyoneEntry("view")));
		Map<String, Object> readForm = WorkflowRequests
			.fieldsOf(WorkflowRequests.read(mvc, owner.sessionJwt(), key));

		MvcTestResult patch = patch(owner, key, FIRST_ETAG, """
				[ { "op": "replace", "path": "/draft/nodes/getTickets_1/request/query/state", "value": "open" } ]
				""");

		((ObjectNode) workflow.at("/draft/nodes/getTickets_1/request/query")).put("state", "open");
		readForm.put("draft", draftOf(workflow.toString()));
		assertThat(patch).as("the patch").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(etagsOf(patch)).as("the header ETag").containsExactly(SECOND_ETAG);
		assertThat(WorkflowRequests.fieldsOf(patch)).as("the read form").isEqualTo(readForm);
		assertRead(owner, key, SECOND_ETAG, readForm);
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow")
			.containsEntry("owner", owner.userId())
			.containsEntry("tenantId", TenantId.SELF_HOST.value())
			.containsEntry("acl", List.of(everyoneEntry("view")));
	}

	/**
	 * After the first operation, the order names a node that the workflow does not have. Core examines only the workflow
	 * after the last operation.
	 */
	@Test
	void patchChangesTheNodesAndTheOrderWhenOnlyTheWorkflowAfterTheLastOperationIsCorrect() {
		LoggedInUser owner = aMember();
		String key = make(owner, withRequests("request_1", "request_2"));

		MvcTestResult patch = patch(owner, key, FIRST_ETAG, """
				[ { "op": "remove", "path": "/draft/nodes/request_1" },
				  { "op": "remove", "path": "/draft/order/0" },
				  { "op": "add", "path": "/draft/order/-", "value": { "alias": "request_3" } },
				  { "op": "add", "path": "/draft/nodes/request_3", "value": REQUEST },
				  { "op": "move", "from": "/draft/order/1", "path": "/draft/order/0" } ]
				""".replace("REQUEST", REQUEST));

		assertThat(patch).as("the patch").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(patch)).containsEntry("draft",
				draftOf(withRequests("request_3", "request_2").toString()));
		assertRead(owner, key, SECOND_ETAG, WorkflowRequests.fieldsOf(patch));
	}

	/** The read form of a workflow without a description has the field {@code description} with {@code null}. */
	@Test
	void patchChangesTheNameAndTheDescriptionAndKeepsTheDraftWhenThePathsNameOnlyThem() {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));

		MvcTestResult first = patch(owner, key, FIRST_ETAG, """
				[ { "op": "test", "path": "/description", "value": null },
				  { "op": "replace", "path": "/description", "value": "Each hour." },
				  { "op": "replace", "path": "/name", "value": "Sync orders" } ]
				""");
		MvcTestResult second = patch(owner, key, SECOND_ETAG, "[ { \"op\": \"remove\", \"path\": \"/description\" } ]");

		assertThat(first).as("the first patch").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(first)).containsEntry("name", "Sync orders")
			.containsEntry("description", "Each hour.")
			.containsEntry("draft", draftOf(named("Sync tickets").toString()));
		assertThat(second).as("the second patch").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(second)).containsEntry("name", "Sync orders")
			.containsEntry("description", null);
		assertRead(owner, key, "\"3\"", WorkflowRequests.fieldsOf(second));
	}

	/** The last operation changes the code of the first script, so a path also names the parts of a script. */
	@Test
	void patchKeepsTheScriptsAsSentWhenItPutsThemIntoAUrlAConditionTheItemsAndABody() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		String key = make(owner, workflow);

		MvcTestResult patch = patch(owner, key, FIRST_ETAG, """
				[ { "op": "replace", "path": "/draft/nodes/createCI_1/url", "value": { "$oc_script": {
				      "inputs": { "id": "{#loop_1.item.$.id}" }, "code": "return id;" } } },
				  { "op": "replace", "path": "/draft/nodes/if_1/condition", "value": { "$oc_script": {
				      "inputs": { "state": "{#loop_1.item.$.state}", "limit": 5 }, "code": "return state === 'open';" } } },
				  { "op": "replace", "path": "/draft/nodes/loop_1/items", "value": { "$oc_script": {
				      "inputs": { "all": "{#getTickets_1.rs.body.$.result}" }, "code": "return all;" } } },
				  { "op": "replace", "path": "/draft/nodes/notify_1/request/body/text",
				    "value": { "$oc_script": { "code": "return 5;" } } },
				  { "op": "replace", "path": "/draft/nodes/createCI_1/url/$oc_script/code",
				    "value": "return 'https://api.example.com/' + encodeURIComponent(id);" } ]
				""");

		((ObjectNode) workflow.at("/draft/nodes/createCI_1")).putObject("url")
			.putObject("$oc_script")
			.put("code", "return 'https://api.example.com/' + encodeURIComponent(id);")
			.putObject("inputs")
			.put("id", "{#loop_1.item.$.id}");
		((ObjectNode) workflow.at("/draft/nodes/if_1")).putObject("condition")
			.putObject("$oc_script")
			.put("code", "return state === 'open';")
			.putObject("inputs")
			.put("state", "{#loop_1.item.$.state}")
			.put("limit", 5);
		((ObjectNode) workflow.at("/draft/nodes/loop_1")).putObject("items")
			.putObject("$oc_script")
			.put("code", "return all;")
			.putObject("inputs")
			.put("all", "{#getTickets_1.rs.body.$.result}");
		((ObjectNode) workflow.at("/draft/nodes/notify_1/request/body")).putObject("text")
			.putObject("$oc_script")
			.put("code", "return 5;");
		assertThat(patch).as("the patch").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(patch)).as("the read form")
			.containsEntry("draft", draftOf(workflow.toString()))
			.containsEntry("warnings", List.of());
		assertRead(owner, key, SECOND_ETAG, WorkflowRequests.fieldsOf(patch));
	}

	@Test
	void patchGivesScriptNotPermittedAndKeepsNothingWhenItPutsAScriptIntoTheHeaderAuthorization() {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult patch = patch(owner, key, FIRST_ETAG, """
				[ { "op": "add", "path": "/draft/nodes/request_1/request", "value": { "header": { "Authorization": {
				    "$oc_script": { "inputs": { "token": "{#webhook.body.$.token}" }, "code": "return token;" } } } } } ]
				""");

		LoginRequests.assertProblem(patch, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(patch, "errors")).as("the errors").containsExactly(
				tuple("request_1", "/draft/nodes/request_1/request/header/Authorization", "script-not-permitted"));
		assertUnchanged(key, before);
	}

	/** The database keeps some of the keys in another form, but a path names the key of the read form. */
	@Test
	void patchFindsAndKeepsEachKeyAndEachDigitWhenTheDraftHasKeysWithAMeaningForMongoDb() {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withRequestBody("""
						{ "a.b": 1, "$set": { "name": "x" }, "owner": { "$ref": "users", "$id": "5" }, "%": 2, "": 3,
						  "_class": "io.opencelium.core.user.store.UserDocument", "a/b~c": 4, "price": 1.50 }
						""")));

		MvcTestResult patch = patch(owner, key, FIRST_ETAG, """
				[ { "op": "test", "path": "BODY/price", "value": 1.5 },
				  { "op": "replace", "path": "BODY/a.b", "value": 1.0 },
				  { "op": "replace", "path": "BODY/$set/name", "value": "y" },
				  { "op": "remove", "path": "BODY/%" },
				  { "op": "replace", "path": "BODY/", "value": null },
				  { "op": "move", "from": "BODY/a~1b~0c", "path": "BODY/%$c" } ]
				""".replace("BODY", "/draft/nodes/request_1/request/body"));

		assertThat(patch).as("the patch").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(patch)).containsEntry("draft", draftOf(WorkflowFixture.withRequestBody("""
				{ "a.b": 1.0, "$set": { "name": "y" }, "owner": { "$ref": "users", "$id": "5" }, "": null,
				  "_class": "io.opencelium.core.user.store.UserDocument", "%$c": 4, "price": 1.50 }
				""")));
		assertRead(owner, key, SECOND_ETAG, WorkflowRequests.fieldsOf(patch));
	}

	/** The operations before and after the failed one are correct. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("failedOperations")
	void patchGivesPatchFailedWithTheIndexAndKeepsNothingWhenOneOperationDoesNotAgreeWithTheWorkflow(String form,
			String operation) {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult patch = patch(owner, key, FIRST_ETAG, between(operation));

		LoginRequests.assertProblem(patch, HttpStatus.CONFLICT, PATCH_FAILED);
		assertThat(patch).bodyJson().extractingPath("$.operation").isEqualTo(1);
		assertUnchanged(key, before);
	}

	static Stream<Arguments> failedOperations() {
		return Stream.of(
				arguments("a test with another value",
						"{ \"op\": \"test\", \"path\": \"/draft/nodes/request_1/method\", \"value\": \"POST\" }"),
				arguments("a remove of an unknown node", "{ \"op\": \"remove\", \"path\": \"/draft/nodes/request_9\" }"),
				arguments("an add of drawing data without a layout",
						"{ \"op\": \"add\", \"path\": \"/draft/layout/request_1\", \"value\": { \"x\": 1 } }"),
				arguments("a move from an unknown place in the order",
						"{ \"op\": \"move\", \"from\": \"/draft/order/1\", \"path\": \"/draft/order/0\" }"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectOperations")
	void patchGivesInvalidPatchWithTheIndexAndKeepsNothingWhenOneOperationIsIncorrect(String form, String operation) {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult patch = patch(owner, key, FIRST_ETAG, between(operation));

		LoginRequests.assertProblem(patch, HttpStatus.BAD_REQUEST, INVALID_PATCH);
		assertThat(patch).bodyJson().extractingPath("$.operation").isEqualTo(1);
		assertUnchanged(key, before);
	}

	static Stream<Arguments> incorrectOperations() {
		return Stream.of(
				arguments("the operation copy",
						"{ \"op\": \"copy\", \"from\": \"/draft/order/0\", \"path\": \"/draft/order/1\" }"),
				arguments("the path of the owner", "{ \"op\": \"replace\", \"path\": \"/owner\", \"value\": \"x\" }"),
				arguments("the from of the key", "{ \"op\": \"move\", \"from\": \"/key\", \"path\": \"/name\" }"),
				arguments("a replace of the full workflow", "{ \"op\": \"replace\", \"path\": \"\", \"value\": {} }"));
	}

	@Test
	void patchKeeps1000OperationsAndGivesInvalidPatchWhenItHas1001Operations() {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		String operation = "{ \"op\": \"replace\", \"path\": \"/name\", \"value\": \"Sync orders\" }";
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult tooMany = patch(owner, key, FIRST_ETAG, Collections.nCopies(1_001, operation).toString());

		LoginRequests.assertProblem(tooMany, HttpStatus.BAD_REQUEST, INVALID_PATCH);
		assertThat(tooMany).bodyJson().extractingPath("$.operation").isEqualTo(1_000);
		assertUnchanged(key, before);
		assertThat(patch(owner, key, FIRST_ETAG, Collections.nCopies(1_000, operation).toString()))
			.as("the patch with 1,000 operations")
			.hasStatusOk();
	}

	/** The last 2 have the same key 2 times in 1 object; the first of them is example A.13 of RFC 6902. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "null", "{}", "{ \"op\": \"remove\", \"path\": \"/description\" }",
			"[ { \"op\": \"replace\", \"path\": \"/name\", \"value\": \"Sync orders\" }", "[] []",
			"[ { \"op\": \"add\", \"path\": \"/description\", \"value\": \"qux\", \"op\": \"remove\" } ]",
			"[ { \"op\": \"add\", \"path\": \"/draft/nodes\", \"value\": { \"a_1\": {}, \"a_1\": {} } } ]" })
	void patchGivesInvalidPatchBodyAndKeepsNothingWhenTheBodyIsNotOneJsonArrayOrRepeatsAKey(String body) {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult patch = patch(owner, key, FIRST_ETAG, body);

		LoginRequests.assertProblem(patch, HttpStatus.BAD_REQUEST, INVALID_PATCH_BODY);
		assertThat(patch).bodyJson().doesNotHavePath("$.operation");
		assertUnchanged(key, before);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "application/json", "application/merge-patch+json", "text/plain" })
	void patchGivesStatus415AndKeepsNothingWhenTheMediaTypeIsNotTheOneOfAJsonPatch(String mediaType) {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG, mediaType,
				bytes(NEW_NAME));

		LoginRequests.assertProblem(patch, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertUnchanged(key, before);
	}

	@Test
	void patchGivesTheReadFormWhenTheMediaTypeIsAJsonPatchWithACharacterSet() {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));

		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"application/json-patch+json;charset=UTF-8", bytes(NEW_NAME));

		assertThat(patch).as("the patch").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(patch)).containsEntry("name", "Sync orders");
	}

	/** With the stored revision number, the patch gets its own error, so only the order of the checks decides. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("refusedPatches")
	void patchExaminesTheAccessAndThenIfMatchBeforeTheBodyWhenCoreRefusesThePatch(String form, String mediaType,
			byte[] body, HttpStatus status, String code) {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);

		LoginRequests.assertProblem(
				WorkflowRequests.patch(mvc, owner.sessionJwt(), UNKNOWN_KEY, null, mediaType, body),
				HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(WorkflowRequests.patch(mvc, owner.sessionJwt(), key, "\"7\"", mediaType, body),
				HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		LoginRequests.assertProblem(WorkflowRequests.patch(mvc, owner.sessionJwt(), key, null, mediaType, body),
				HttpStatus.PRECONDITION_REQUIRED, "revision-required");
		LoginRequests.assertProblem(
				WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG, mediaType, body), status, code);
		assertUnchanged(key, before);
	}

	static Stream<Arguments> refusedPatches() {
		String patch = WorkflowRequests.JSON_PATCH;
		return Stream.of(
				arguments("another media type", "application/json", bytes(NEW_NAME), HttpStatus.UNSUPPORTED_MEDIA_TYPE,
						"unsupported-media-type"),
				arguments("a body larger than 5 MB", patch, bytes(NEW_NAME + " ".repeat(LIMIT_BYTES)),
						HttpStatus.CONTENT_TOO_LARGE, "body-too-large"),
				arguments("a body that is no JSON array", patch, bytes("{}"), HttpStatus.BAD_REQUEST, INVALID_PATCH_BODY),
				arguments("an incorrect operation", patch, bytes("[ { \"op\": \"copy\" } ]"), HttpStatus.BAD_REQUEST,
						INVALID_PATCH),
				arguments("a failed operation", patch, bytes("[ { \"op\": \"remove\", \"path\": \"/draft/order/9\" } ]"),
						HttpStatus.CONFLICT, PATCH_FAILED),
				arguments("a workflow with an error after the patch", patch,
						bytes("[ { \"op\": \"remove\", \"path\": \"/draft/nodes/request_1/url\" } ]"),
						HttpStatus.BAD_REQUEST, INVALID_WORKFLOW));
	}

	/** The order still names the removed node, and the new field is unknown. */
	@Test
	void patchGivesEachErrorOfTheFullWorkflowAndKeepsNothingWhenThePatchedWorkflowIsIncorrect() {
		LoggedInUser owner = aMember();
		String key = make(owner, withRequests("request_1", "request_2"));
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult patch = patch(owner, key, FIRST_ETAG, """
				[ { "op": "remove", "path": "/draft/nodes/request_2" },
				  { "op": "add", "path": "/draft/nodes/request_1/colour", "value": "red" },
				  { "op": "remove", "path": "/name" } ]
				""");

		LoginRequests.assertProblem(patch, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(patch, "errors")).as("the errors")
			.containsExactlyInAnyOrder(tuple(null, "/name", "missing-field"),
					tuple("request_1", "/draft/nodes/request_1/colour", "unknown-field"),
					tuple(null, "/draft/order/1/alias", "alias-unknown"));
		assertUnchanged(key, before);
	}

	/**
	 * The patch adds 300 values with 400 lists in each other, which the JSON reader permits. Then it moves each value
	 * into the innermost list of the next one, so the last one has 120,000 levels.
	 */
	@Test
	void patchGivesOutsideLimitsAndKeepsNothingWhenItMakes120000LevelsFromSmallValues() {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);
		String body = "/draft/nodes/request_1/request/body";
		List<String> values = new ArrayList<>();
		List<String> moves = new ArrayList<>();
		for (int i = 0; i < 300; i++) {
			values.add("\"v" + i + "\": " + "[".repeat(400) + "]".repeat(400));
			if (i > 0) {
				moves.add("{ \"op\": \"move\", \"from\": \"" + body + "/v" + (i - 1) + "\", \"path\": \"" + body + "/v" + i
						+ "/0".repeat(399) + "/-\" }");
			}
		}

		MvcTestResult patch = patch(owner, key, FIRST_ETAG,
				"[ { \"op\": \"add\", \"path\": \"/draft/nodes/request_1/request\", \"value\": { \"body\": { "
						+ String.join(", ", values) + " } } }, " + String.join(", ", moves) + " ]");

		LoginRequests.assertProblem(patch, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(patch, "errors")).as("the errors")
			.singleElement()
			.satisfies(error -> assertThat(error.toList()).startsWith("request_1").endsWith("outside-limits"));
		assertUnchanged(key, before);
	}

	/** The body of each patch is smaller than 5 MB. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("patchesThatMakeALargeWorkflow")
	void patchGivesStatus413AndKeepsNothingWhenThePatchedWorkflowIsTooLarge(String form, byte[] workflow,
			String patch) {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
		Document before = StoredWorkflows.workflow(mongo, key);
		assertThat(bytes(patch).length).as("the size of the body").isLessThan(LIMIT_BYTES);

		MvcTestResult result = patch(owner, key, FIRST_ETAG, patch);

		LoginRequests.assertProblem(result, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertUnchanged(key, before);
	}

	/**
	 * The first patch adds 900,000 characters of 2 bytes to a workflow of 4,194,304 bytes, so the result has more than
	 * 5,242,880 bytes and fewer characters than that. A list of 2,500,000 small numbers has approximately 5 MB in JSON
	 * and 32 MB in the form of MongoDB.
	 */
	static Stream<Arguments> patchesThatMakeALargeWorkflow() {
		return Stream.of(
				arguments("a JSON text larger than 5 MB in bytes, but not in characters",
						WorkflowFixture.ofSize(4_194_304),
						"[ { \"op\": \"add\", \"path\": \"/draft/nodes/request_1/request/body/more\", \"value\": \""
								+ "\u00fc".repeat(900_000) + "\" } ]"),
				arguments("a list that is too large for the database", bytes(named("Sync tickets").toString()),
						"[ { \"op\": \"add\", \"path\": \"/draft/nodes/request_1/request\", \"value\": { \"body\": ["
								+ "1,".repeat(2_499_999) + "1] } } ]"));
	}

	@Test
	void patchGivesNameInUseAndKeepsNothingWhenAnotherWorkflowOfTheOwnerHasTheNameInAnyCase() {
		LoggedInUser owner = aMember();
		make(owner, named("Close Tickets"));
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);
		String patch = "[ { \"op\": \"replace\", \"path\": \"/name\", \"value\": \"close TICKETS\" } ]";

		LoginRequests.assertProblem(patch(owner, key, FIRST_ETAG, patch), HttpStatus.CONFLICT, "workflow-name-in-use");
		LoginRequests.assertProblem(patch(owner, key, SECOND_ETAG, patch), HttpStatus.PRECONDITION_FAILED,
				REVISION_MISMATCH);
		assertUnchanged(key, before);
	}

	/** No OpenCelium user can use a deleted connector, so only a node without a change can keep it. */
	@Test
	void patchGivesAWarningForTheConnectorWhenAnotherNodeChangesAndAnErrorWhenItsNodeChanges() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "operation", "connector": "KEY", "method": "POST", "url": "{url}/tickets",
				  "request": { "body": { "$set": 1.50 } } }
				""".replace("KEY", connector));
		nodes.put("request_1", REQUEST);
		String key = make(owner, WorkflowFixture.withNodes(nodes));
		assertThat(ConnectorRequests.delete(mvc, owner.sessionJwt(), connector)).as("the delete of the connector")
			.hasStatus(HttpStatus.NO_CONTENT);
		Tuple notUsable = tuple("getTickets_1", "/draft/nodes/getTickets_1/connector", "connector-not-usable");

		MvcTestResult ofAnotherNode = patch(owner, key, FIRST_ETAG,
				"[ { \"op\": \"replace\", \"path\": \"/draft/nodes/request_1/method\", \"value\": \"POST\" } ]");
		MvcTestResult ofItsNode = patch(owner, key, SECOND_ETAG,
				"[ { \"op\": \"replace\", \"path\": \"/draft/nodes/getTickets_1/method\", \"value\": \"PUT\" } ]");

		assertThat(ofAnotherNode).as("the patch of another node").hasStatusOk();
		assertThat(findings(ofAnotherNode, "warnings")).as("the warnings").containsExactly(notUsable);
		LoginRequests.assertProblem(ofItsNode, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(ofItsNode, "errors")).as("the errors").containsExactly(notUsable);
		assertRead(owner, key, SECOND_ETAG, WorkflowRequests.fieldsOf(ofAnotherNode));
	}

	/**
	 * The revision number of the patch is correct at its first check. Core could apply the first patch to the changed
	 * workflow without an error. The second one fails there, because the other client gives the workflow a description,
	 * but the old revision number comes before the failed operation.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { NEW_NAME, NEW_NAME_WITHOUT_A_DESCRIPTION })
	void patchGivesRevisionMismatchAndKeepsTheOtherChangeWhenTheWorkflowChangesWhileTheBodyArrives(String text) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String key = make(owner, named("Sync tickets"));
		StoredWorkflows.setField(mongo, key, "acl", List.of(userEntry(editor, "edit")));
		ObjectNode ofTheOtherClient = named("Sync tickets").put("description", "The change of the other client.");
		lateBody.set(() -> assertThat(WorkflowRequests.change(mvc, editor.sessionJwt(), key, FIRST_ETAG,
				ofTheOtherClient.toString()))
			.as("the change of the other client")
			.hasStatusOk());

		MvcTestResult patch = patch(owner, key, FIRST_ETAG, text);

		LoginRequests.assertProblem(patch, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		assertThat(lateBody.isWaiting()).as("the other change still waits").isFalse();
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow")
			.containsEntry("name", "Sync tickets")
			.containsEntry("description", "The change of the other client.")
			.containsEntry("revision", 2L);
	}

	@Test
	void patchGivesWorkflowNotFoundAndMakesNoWorkflowWhenTheWorkflowIsDeletedWhileTheBodyArrives() {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		lateBody.set(() -> assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), key)).as("the delete")
			.hasStatus(HttpStatus.NO_CONTENT));

		MvcTestResult patch = patch(owner, key, FIRST_ETAG, NEW_NAME);

		LoginRequests.assertProblem(patch, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(lateBody.isWaiting()).as("the delete still waits").isFalse();
		assertThat(StoredWorkflows.findWorkflow(mongo, key)).as("the stored workflow").isNull();
	}

	/** A move keeps the revision number, so only the access of the old owner refuses the patch. */
	@Test
	void patchGivesWorkflowNotFoundAndKeepsNothingWhenTheWorkflowGetsANewOwnerWhileTheBodyArrives() {
		LoggedInUser oldOwner = aMember();
		LoggedInUser newOwner = aMember();
		String key = make(oldOwner, named("Sync tickets"));
		Document moved = new Document(StoredWorkflows.workflow(mongo, key)).append("owner", newOwner.userId());
		lateBody.set(() -> StoredWorkflows.setField(mongo, key, "owner", newOwner.userId()));

		MvcTestResult patch = patch(oldOwner, key, FIRST_ETAG, NEW_NAME);

		LoginRequests.assertProblem(patch, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(lateBody.isWaiting()).as("the move still waits").isFalse();
		assertUnchanged(key, moved);
	}

	/**
	 * The 2 patches change different parts, so a workflow with the 2 changes shows that core kept both. They come from 2
	 * OpenCelium users, because core handles 1 workflow request of a user at a time.
	 */
	@Test
	void patchKeepsOnePatchWhenTwoPatchesWithTheSameRevisionNumberRunAtTheSameTime() throws Exception {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String newDescription = "[ { \"op\": \"add\", \"path\": \"/description\", \"value\": \"Each hour.\" } ]";

		for (int round = 0; round < 10; round++) {
			String oldName = "Sync round " + round;
			String newName = "Sync first " + round;
			String key = make(owner, named(oldName));
			StoredWorkflows.setField(mongo, key, "acl", List.of(userEntry(editor, "edit")));
			String nameChange = NEW_NAME.replace("Sync orders", newName);
			CyclicBarrier together = new CyclicBarrier(2);
			List<Integer> statusCodes = new ArrayList<>();
			try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
				List<Future<MvcTestResult>> sent = Stream.of(nameChange, newDescription)
					.map(patch -> threads.submit(() -> {
						together.await(30, TimeUnit.SECONDS);
						return patch(patch.equals(nameChange) ? owner : editor, key, FIRST_ETAG, patch);
					}))
					.toList();
				for (Future<MvcTestResult> result : sent) {
					statusCodes.add(result.get(60, TimeUnit.SECONDS).getResponse().getStatus());
				}
			}

			assertThat(statusCodes).as("the status codes of the 2 patches").containsExactlyInAnyOrder(200, 412);
			boolean firstKept = statusCodes.getFirst() == 200;
			MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
			assertThat(etagsOf(read)).as("the header ETag of the read").containsExactly(SECOND_ETAG);
			assertThat(WorkflowRequests.fieldsOf(read)).as("the read after the 2 patches")
				.containsEntry("name", firstKept ? newName : oldName)
				.containsEntry("description", firstKept ? null : "Each hour.");
		}
	}

	/**
	 * The test compares the patch of the workflow of another owner with the same request after the workflow is gone, so
	 * that the 2 responses can be equal in each byte.
	 */
	@Test
	void patchGivesTheResponseOfAnUnknownKeyAndKeepsNothingWhenTheWorkflowBelongsToAnotherOwner() {
		String key = make(aMember(), named("Sync tickets"));
		LoggedInUser other = aMember();
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult ofAnother = patch(other, key, FIRST_ETAG, NEW_NAME);

		assertUnchanged(key, before);
		long removed = mongo.getCollection(StoredWorkflows.COLLECTION).deleteOne(new Document("_id", key))
			.getDeletedCount();
		assertThat(removed).as("the removed workflows").isEqualTo(1L);
		MvcTestResult ofUnknown = patch(other, key, FIRST_ETAG, NEW_NAME);
		for (MvcTestResult response : List.of(ofAnother, ofUnknown)) {
			LoginRequests.assertProblem(response, HttpStatus.NOT_FOUND, NOT_FOUND);
			assertThat(etagsOf(response)).as("the header ETag").isEmpty();
		}
		assertThat(LoginRequests.bodyOf(ofAnother)).as("the body").isEqualTo(LoginRequests.bodyOf(ofUnknown));
	}

	@Test
	void patchGivesTheReadFormAndKeepsTheOwnerWhenTheTenantAdminPatchesAWorkflowOfAnotherOwner() {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));

		MvcTestResult patch = patch(anAdmin(), key, FIRST_ETAG, NEW_NAME);

		assertThat(patch).as("the patch of the tenant admin").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(patch)).containsEntry("name", "Sync orders")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, owner));
		assertRead(owner, key, SECOND_ETAG, WorkflowRequests.fieldsOf(patch));
	}

	/** Core accepts the session JWT of the deleted owner until it expires. */
	@Test
	void patchGivesTheReadFormToTheNewOwnerAndWorkflowNotFoundToTheOldOwnerWhenTheOldOwnerWasDeleted() {
		LoggedInUser oldOwner = aMember();
		LoggedInUser newOwner = aMember();
		String key = make(oldOwner, named("Sync tickets"));
		assertThat(UserRequests.delete(mvc, anAdmin().sessionJwt(), oldOwner.userId(), newOwner.userId()))
			.as("the delete of the old owner")
			.hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult ofTheOldOwner = patch(oldOwner, key, FIRST_ETAG, NEW_NAME);
		MvcTestResult ofTheNewOwner = patch(newOwner, key, FIRST_ETAG, NEW_NAME);

		LoginRequests.assertProblem(ofTheOldOwner, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(ofTheNewOwner).as("the patch of the new owner").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(ofTheNewOwner)).containsEntry("name", "Sync orders")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, newOwner));
	}

	/** The session JWT of the deleted tenant admin has the role {@code ADMIN} until it expires. */
	@Test
	void patchGivesStatus401WithoutABodyAndKeepsNothingWhenTheTenantAdminWasDeletedAfterItsLogin() {
		String key = make(aMember(), named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);
		LoggedInUser admin = anAdmin();
		DeleteResult deleted = mongo.remove(new Query(where("_id").is(admin.userId())), UserDocument.class);
		assertThat(deleted.getDeletedCount()).as("the deleted user documents").isEqualTo(1);

		MvcTestResult patch = patch(admin, key, FIRST_ETAG, NEW_NAME);

		assertThat(patch).hasStatus(HttpStatus.UNAUTHORIZED).bodyText().isEmpty();
		assertUnchanged(key, before);
	}

	/** The owner had the role {@code MEMBER} at the make, and its later session JWT has no role. */
	@Test
	void patchNeedsASessionJwtAndNoRoleWhenTheOwnerPatchesTheWorkflow() {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);
		String withoutARole = SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, owner.userId(), Set.of());

		MvcTestResult withoutASession = mvc.patch()
			.uri(WorkflowRequests.PATH + "/{key}", key)
			.header(HttpHeaders.IF_MATCH, FIRST_ETAG)
			.header(HttpHeaders.CONTENT_TYPE, WorkflowRequests.JSON_PATCH)
			.content(NEW_NAME)
			.exchange();

		assertThat(withoutASession).as("the patch without a session JWT").hasStatus(HttpStatus.UNAUTHORIZED);
		assertUnchanged(key, before);
		assertThat(WorkflowRequests.patch(mvc, withoutARole, key, FIRST_ETAG, NEW_NAME))
			.as("the patch without a role")
			.hasStatusOk();
	}

	/**
	 * An operator can set these levels to follow a request. The third patch has the operation {@code copy}, and the
	 * fourth one ends before its last bracket, so the text of an exception of the JSON reader can hold a part of the
	 * body.
	 */
	@Test
	void patchShowsNoValueInTheLogAndInAnErrorWhenTheWebLogIsAtTraceAndTheDataAccessAndCoreLogsAreAtDebug(
			CapturedOutput output) {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		String operation = """
				{ "op": "add", "path": "/draft/nodes/request_1/request",
				  "value": { "query": { "state": "MARKER" }, "header": { "X-Api-Key": "MARKER" }, "body": "MARKER" } }
				""".replace("MARKER", marker);
		setLogLevel("org.springframework.web", LogLevel.TRACE);
		setLogLevel("org.springframework.data.mongodb", LogLevel.DEBUG);
		setLogLevel("io.opencelium", LogLevel.DEBUG);

		MvcTestResult kept = patch(owner, key, FIRST_ETAG, "[ " + operation + " ]");
		MvcTestResult failed = patch(owner, key, SECOND_ETAG, "[ { \"op\": \"test\", \"path\": "
				+ "\"/draft/nodes/request_1/request/body\", \"value\": \"" + marker + "2\" } ]");
		MvcTestResult invalid = patch(owner, key, SECOND_ETAG, "[ " + operation.replace("\"add\"", "\"copy\"") + " ]");
		MvcTestResult notJson = patch(owner, key, SECOND_ETAG, "[ " + operation);
		MvcTestResult incorrect = patch(owner, key, SECOND_ETAG,
				"[ { \"op\": \"add\", \"path\": \"/draft/nodes/request_1/colour\", \"value\": \"" + marker + "\" } ]");

		assertThat(kept).as("the patch that core keeps").hasStatusOk();
		LoginRequests.assertProblem(failed, HttpStatus.CONFLICT, PATCH_FAILED);
		LoginRequests.assertProblem(invalid, HttpStatus.BAD_REQUEST, INVALID_PATCH);
		LoginRequests.assertProblem(notJson, HttpStatus.BAD_REQUEST, INVALID_PATCH_BODY);
		LoginRequests.assertProblem(incorrect, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		for (MvcTestResult refused : List.of(failed, invalid, notJson, incorrect)) {
			assertThat(refused).bodyText().doesNotContain(marker);
		}
		assertThat(output.getAll().lines()).as("the log lines of Spring at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE ") && line.contains("o.s."));
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/**
	 * The database refuses the workflow name of the test with a rule of the collection. The text of that refusal can
	 * hold a value of the workflow, and the marker is also a value of the node.
	 */
	@Test
	void patchGivesStatus500WithoutAValueInTheResponseAndInTheLogWhenTheDatabaseRefusesTheChange(
			CapturedOutput output) {
		LoggedInUser owner = aMember();
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		String text = """
				[ { "op": "replace", "path": "/name", "value": "MARKER" },
				  { "op": "add", "path": "/draft/nodes/request_1/request", "value": { "body": "MARKER" } } ]
				""".replace("MARKER", marker);

		MvcTestResult patch;
		setRuleOfTheCollection(new Document("name", new Document("$ne", marker)));
		try {
			patch = patch(owner, key, FIRST_ETAG, text);
		}
		finally {
			setRuleOfTheCollection(new Document());
		}

		LoginRequests.assertProblem(patch, HttpStatus.INTERNAL_SERVER_ERROR, "change-failed");
		assertThat(patch).bodyText().doesNotContain(marker);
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

	private MvcTestResult patch(LoggedInUser sender, String key, String ifMatch, String patch) {
		return WorkflowRequests.patch(mvc, sender.sessionJwt(), key, ifMatch, patch);
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	/** The read gives the header {@code ETag} and the read form. */
	private void assertRead(LoggedInUser reader, String key, String etag, Map<String, Object> readForm) {
		MvcTestResult read = WorkflowRequests.read(mvc, reader.sessionJwt(), key);
		assertThat(read).as("the read after the patch").hasStatusOk();
		assertThat(etagsOf(read)).as("the header ETag of the read").containsExactly(etag);
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read after the patch").isEqualTo(readForm);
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

	private static Object draftOf(String workflow) {
		return WorkflowRequests.fieldsOf(workflow).get("draft");
	}

	/** A patch with the operation at the index 1, between 2 operations that agree with each workflow. */
	private static String between(String operation) {
		return "[ { \"op\": \"replace\", \"path\": \"/name\", \"value\": \"Sync orders\" }, " + operation
				+ ", { \"op\": \"add\", \"path\": \"/description\", \"value\": \"Each hour.\" } ]";
	}

	/** A correct workflow with the name and the raw request {@code request_1}. */
	private static ObjectNode named(String name) {
		return withRequests("request_1").put("name", name);
	}

	/** A correct workflow with a raw request for each alias, in this order. */
	private static ObjectNode withRequests(String... aliases) {
		Map<String, String> nodes = new LinkedHashMap<>();
		for (String alias : aliases) {
			nodes.put(alias, REQUEST);
		}
		return WorkflowFixture.withNodes(nodes);
	}

	private static byte[] bytes(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** A new OpenCelium user with the role {@code ADMIN}, a tenant admin, logged in. */
	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

}
