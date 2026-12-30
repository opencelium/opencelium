package io.opencelium.core.workflow.store;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.result.DeleteResult;
import org.bson.Document;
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
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.user.store.UserDocument;
import io.opencelium.core.workflow.shared.BodyReader;
import io.opencelium.core.workflow.shared.BodyResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * An OpenCelium user with the role {@code MEMBER} or {@code ADMIN} makes a workflow with {@code POST /api/workflows}.
 * The response has the status code 201, the revision number 1 in the header {@code ETag}, and the read form: a new
 * workflow key, the workflow name, the description or {@code null}, the username of the sender as the owner, the draft
 * as the sender built it, and the warnings. Core ignores the fields {@code key}, {@code owner} and {@code warnings} of
 * the body, removes the layout entries of unknown aliases, and adds no default value.
 * <p>
 * Core refuses a make and keeps nothing: 400 and {@code invalid-workflow} with each error and each warning that the
 * check endpoint gives for the same body, 400 and {@code invalid-workflow-body} for a body that is not 1 JSON object or
 * repeats a key, 401 for a sender that was deleted after its login, 403 and {@code access-denied} for a sender without
 * a role, 409 and {@code workflow-name-in-use} for a workflow name of the owner, not case-sensitive, also when 2 makes
 * run at the same time, 413 and {@code body-too-large} for a body larger than 5 MB, where 1 MB is 1,048,576 bytes, and
 * for a workflow that is too large for the database, and 415 for another media type than JSON. The workflow name of
 * another owner is permitted. No log line holds a value of a node, also after an unexpected error of the database.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkflowMakeIntegrationTest {

	private static final String WORKFLOWS = "workflows";

	private static final String NAME_IN_USE = "workflow-name-in-use";

	private static final String WEB_LOGGER = "org.springframework.web";

	/** The loggers of the data access of Spring and of core, which an operator sets to DEBUG to follow a request. */
	private static final List<String> DEBUG_LOGGERS = List.of("org.springframework.data.mongodb", "io.opencelium");

	/** The largest body: 5 MB. */
	private static final int LIMIT_BYTES = 5_242_880;

	/** A raw request with only its necessary fields. */
	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowMakeIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	WorkflowService workflows;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void makeGivesCreatedWithTheReadFormTheFirstEtagAndTheSenderAsOwnerWhenTheWorkflowHasEachNodeType() {
		LoggedInUser sender = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, sender);
		String workflow = WorkflowFixture.withEachNodeType(connector).toString();

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);

		String key = WorkflowRequests.keyOf(make);
		assertThat(make).hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(make.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		assertThat(WorkflowRequests.fieldsOf(make))
			.containsOnlyKeys("key", "name", "description", "owner", "access", "settings", "appliedSettings", "draft",
					"warnings")
			.containsEntry("name", "Sync tickets to CMDB")
			.containsEntry("description", "Makes a CI for each open ticket.")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, sender))
			.containsEntry("access", "admin")
			.containsEntry("draft", WorkflowRequests.fieldsOf(workflow).get("draft"))
			.containsEntry("warnings", List.of());
		Document stored = mongo.getCollection(WORKFLOWS).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored workflow").isNotNull()
			.containsEntry("owner", sender.userId())
			.containsEntry("tenantId", TenantId.SELF_HOST.value());
	}

	/** The body is the read form of a workflow of another OpenCelium user, with its key, its owner and its warning. */
	@Test
	void makeGivesANewKeyAndTheSenderAsOwnerWhenTheBodyHasTheKeyTheOwnerAndTheWarningsOfAnotherWorkflow() {
		LoggedInUser other = aMember();
		MvcTestResult first = WorkflowRequests.make(mvc, other.sessionJwt(), withAnEmptyLoop().toString());
		String keyOfTheOther = WorkflowRequests.keyOf(first);
		LoggedInUser sender = aMember();
		ObjectNode body = WorkflowFixture.withNode("request_1", REQUEST);
		body.put("key", keyOfTheOther);
		body.put("owner", LoginRequests.usernameOf(mongo, other));
		body.set("warnings", InvokerChanges.jsonOf(LoginRequests.bodyOf(first)).get("warnings"));

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), body.toString());

		assertThat(WorkflowRequests.keyOf(make)).as("the workflow key").isNotEqualTo(keyOfTheOther);
		assertThat(WorkflowRequests.fieldsOf(make)).containsEntry("owner", LoginRequests.usernameOf(mongo, sender))
			.containsEntry("warnings", List.of());
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isEqualTo(1);
		assertThat(workflowsOf(other)).as("the workflows of the other user").isEqualTo(1);
	}

	/** The raw request has no protocol and no media type, the loop has no concurrency, and the draft has no layout. */
	@Test
	void makeAddsNoDefaultValueWhenTheWorkflowHasOnlyTheNecessaryFields() {
		String workflow = withAnEmptyLoop().toString();

		MvcTestResult make = WorkflowRequests.make(mvc, aMember().sessionJwt(), workflow);

		WorkflowRequests.keyOf(make);
		assertThat(WorkflowRequests.fieldsOf(make)).containsEntry("description", null)
			.containsEntry("draft", WorkflowRequests.fieldsOf(workflow).get("draft"));
	}

	@Test
	void makeRemovesTheLayoutOfAnAliasWhenNoNodeHasTheAlias() {
		ObjectNode workflow = WorkflowFixture.withNode("request_1", REQUEST);
		ObjectNode layout = ((ObjectNode) workflow.get("draft")).putObject("layout");
		layout.putObject("request_1").put("x", 80).put("y", 120);
		layout.putObject("request_2").put("x", 160).put("y", 120);

		MvcTestResult make = WorkflowRequests.make(mvc, aMember().sessionJwt(), workflow.toString());

		WorkflowRequests.keyOf(make);
		assertThat(make).bodyJson().extractingPath("$.draft.layout")
			.isEqualTo(Map.of("request_1", Map.of("x", 80, "y", 120)));
	}

	@Test
	void makeGivesCreatedWithTheWarningWhenALoopHoldsNoNode() {
		MvcTestResult make = WorkflowRequests.make(mvc, aMember().sessionJwt(), withAnEmptyLoop().toString());

		WorkflowRequests.keyOf(make);
		List<Map<String, Object>> warnings = JsonPath.read(LoginRequests.bodyOf(make), "$.warnings");
		assertThat(warnings).singleElement().satisfies(warning -> assertThat(warning)
			.containsOnlyKeys("alias", "path", "code", "message")
			.containsEntry("alias", "loop_1")
			.containsEntry("path", "/draft/order/1")
			.containsEntry("code", "block-empty"));
	}

	/** The 2 branches of the parallel hold no node, so the response also has 2 warnings. */
	@Test
	void makeGivesStatus400WithTheTwoErrorsAndTheWarningsOfTheCheckAndKeepsNothingWhenTwoNodesAreIncorrect() {
		LoggedInUser sender = aMember();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("request_1", "{ \"type\": \"request\", \"method\": \"GET\" }");
		nodes.put("parallel_1", "{ \"type\": \"parallel\", \"colour\": \"red\" }");
		String workflow = WorkflowFixture.withNodes(nodes).toString();

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		List<Map<String, Object>> errors = JsonPath.read(LoginRequests.bodyOf(make), "$.errors");
		List<Map<String, Object>> warnings = JsonPath.read(LoginRequests.bodyOf(make), "$.warnings");
		assertThat(errors)
			.extracting(error -> error.get("alias"), error -> error.get("path"), error -> error.get("code"))
			.containsExactlyInAnyOrder(tuple("request_1", "/draft/nodes/request_1/url", "missing-field"),
					tuple("parallel_1", "/draft/nodes/parallel_1/colour", "unknown-field"));
		assertThat(warnings).extracting(warning -> warning.get("path"), warning -> warning.get("code"))
			.containsExactlyInAnyOrder(tuple("/draft/order/1/branches/0", "block-empty"),
					tuple("/draft/order/1/branches/1", "block-empty"));
		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow);
		assertThat(check).as("the check of the same body").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(check)).as("the check of the same body").containsEntry("errors", errors)
			.containsEntry("warnings", warnings);
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	@Test
	void makeGivesOutsideLimitsAndKeepsNothingWhenTheTimeLimitOfANodeIs301() {
		LoggedInUser sender = aMember();

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(),
				WorkflowFixture.withNode("request_1", withTheTimeLimit("301")).toString());

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		List<Map<String, Object>> errors = JsonPath.read(LoginRequests.bodyOf(make), "$.errors");
		assertThat(errors)
			.extracting(error -> error.get("alias"), error -> error.get("path"), error -> error.get("code"))
			.containsExactly(tuple("request_1", "/draft/nodes/request_1/timeoutSeconds", "outside-limits"));
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	@Test
	void makeKeepsTheTimeLimitOfANodeAndAddsNoDefaultToTheOtherNodeWhenOnly1NodeHasOne() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("request_1", withTheTimeLimit("120"));
		nodes.put("request_2", REQUEST);

		String key = WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, aMember().sessionJwt(), WorkflowFixture.withNodes(nodes).toString()));

		Document stored = StoredWorkflows.workflow(mongo, key).get("nodes", Document.class);
		assertThat(stored.get("request_1", Document.class)).as("the node with the time limit")
			.containsEntry("timeoutSeconds", 120);
		assertThat(stored.get("request_2", Document.class)).as("the node without a time limit")
			.doesNotContainKey("timeoutSeconds");
	}

	/** The message names each reserved word, so that the user finds a permitted alias at once. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "global", "webhook", "run" })
	void makeGivesInvalidAliasAndKeepsNothingWhenTheAliasOfANodeIsAReservedWord(String alias) {
		LoggedInUser sender = aMember();

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(),
				WorkflowFixture.withNode(alias, REQUEST).toString());

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		List<Map<String, Object>> errors = JsonPath.read(LoginRequests.bodyOf(make), "$.errors");
		assertThat(errors)
			.extracting(error -> error.get("alias"), error -> error.get("path"), error -> error.get("code"))
			.containsExactly(tuple(alias, "/draft/nodes/" + alias, "invalid-alias"));
		assertThat(errors.getFirst().get("message")).as("the message")
			.asString()
			.containsPattern("\\bglobal\\b")
			.containsPattern("\\bwebhook\\b")
			.containsPattern("\\brun\\b");
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	/**
	 * The database adds 33 zeros to this number, and it changes half of a surrogate pair into another character. The
	 * JSON escape is the only form of that half in a body.
	 */
	@Test
	void makeGivesStatus400AndKeepsNothingWhenTheDatabaseChangesANumberAndATextOfTheBody() {
		LoggedInUser sender = aMember();
		String workflow = WorkflowFixture.withRequestBody("{ \"count\": 1E+6144, \"text\": \"open\\ud83d\" }");

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		List<Map<String, Object>> errors = JsonPath.read(LoginRequests.bodyOf(make), "$.errors");
		assertThat(errors)
			.extracting(error -> error.get("alias"), error -> error.get("path"), error -> error.get("code"))
			.containsExactlyInAnyOrder(
					tuple("request_1", "/draft/nodes/request_1/request/body/count", "outside-limits"),
					tuple("request_1", "/draft/nodes/request_1/request/body/text", "invalid-value"));
		assertThat(errors).extracting(error -> error.get("message"))
			.as("the messages")
			.allSatisfy(message -> assertThat(message).asString().isNotBlank().doesNotContain("6144", "open"));
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatCoreCannotRead")
	void makeGivesStatus400AndKeepsNothingWhenTheBodyRepeatsAKeyOrIsNoJsonObject(String form, String body) {
		LoggedInUser sender = aMember();

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), body);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow-body");
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	static Stream<Arguments> bodiesThatCoreCannotRead() {
		String workflow = WorkflowFixture.withNode("parallel_1", "{ \"type\": \"parallel\" }").toString();
		String node = "\"parallel_1\":{\"type\":\"parallel\"}";
		return Stream.of(arguments("an alias 2 times in nodes", workflow.replace(node, node + "," + node)),
				arguments("a key 2 times in the body of a request",
						WorkflowFixture.withRequestBody("{ \"title\": \"a\", \"title\": \"b\" }")),
				arguments("a list", "[" + workflow + "]"), arguments("no JSON", "nodes"));
	}

	@Test
	void makeGivesStatus401WithoutABodyAndKeepsNothingWhenTheSenderWasDeletedAfterItsLogin() {
		LoggedInUser sender = aMember();
		DeleteResult deleted = mongo.remove(new Query(where("_id").is(sender.userId())), UserDocument.class);
		assertThat(deleted.getDeletedCount()).as("the deleted user documents").isEqualTo(1);

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(),
				WorkflowFixture.withNode("request_1", REQUEST).toString());

		assertThat(make).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(make).bodyText().isEmpty();
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	@Test
	void makeGivesAccessDeniedAndKeepsNothingWhenTheSenderHasNoRole() {
		LoggedInUser sender = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(),
				WorkflowFixture.withNode("request_1", REQUEST).toString());

		LoginRequests.assertProblem(make, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { Roles.MEMBER, Roles.ADMIN })
	void makeGivesCreatedAndKeepsTheWorkflowWhenTheSenderHasTheRole(String role) {
		LoggedInUser sender = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, role);

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(),
				WorkflowFixture.withNode("request_1", REQUEST).toString());

		WorkflowRequests.keyOf(make);
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isEqualTo(1);
	}

	@Test
	void makeGivesWorkflowNameInUseAndKeepsOneWorkflowWhenTheOwnerHasTheNameAlsoInOtherCase() {
		LoggedInUser owner = aMember();
		WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), named("Sync Tickets")));

		for (String name : List.of("Sync Tickets", "SYNC TICKETS", "sync tickets")) {
			MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), named(name));

			LoginRequests.assertProblem(make, HttpStatus.CONFLICT, NAME_IN_USE);
		}
		assertThat(workflowsOf(owner)).as("the workflows of the owner").isEqualTo(1);
	}

	@Test
	void makeGivesCreatedWithTheSameNameWhenOnlyAWorkflowOfAnotherOwnerHasTheName() {
		WorkflowRequests.keyOf(WorkflowRequests.make(mvc, aMember().sessionJwt(), named("Sync Tickets")));

		MvcTestResult make = WorkflowRequests.make(mvc, aMember().sessionJwt(), named("Sync Tickets"));

		WorkflowRequests.keyOf(make);
		assertThat(WorkflowRequests.fieldsOf(make)).containsEntry("name", "Sync Tickets");
	}

	/**
	 * 1 core handles 1 workflow request of a user at a time, but 2 cores can handle 2 makes of the user at the same time.
	 * So the test calls the service, which has no line.
	 */
	@Test
	void makeKeepsOneWorkflowWhenTwoMakesWithTheSameNameRunAtTheSameTime() throws Exception {
		LoggedInUser owner = aMember();
		UserPrincipal principal = new UserPrincipal(owner.userId(), TenantId.SELF_HOST, "session-1",
				Set.of(Roles.MEMBER));
		byte[] body = named("Sync Race").getBytes(StandardCharsets.UTF_8);

		List<Class<?>> results = new ArrayList<>();
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			CyclicBarrier together = new CyclicBarrier(2);
			Callable<Class<?>> make = () -> {
				BodyResult.Read read = (BodyResult.Read) BodyReader.readRequest(MediaType.APPLICATION_JSON_VALUE, null,
						new ByteArrayInputStream(body));
				AtomicReference<MakeResult> result = new AtomicReference<>();
				together.await(30, TimeUnit.SECONDS);
				tenantRunner.run(TenantId.SELF_HOST, () -> result.set(workflows.make(principal, read.body())));
				return result.get().getClass();
			};
			for (Future<Class<?>> result : List.of(threads.submit(make), threads.submit(make))) {
				results.add(result.get(60, TimeUnit.SECONDS));
			}
		}

		assertThat(results).as("the results of the 2 makes")
			.containsExactlyInAnyOrder(MakeResult.Made.class, MakeResult.NameInUse.class);
		assertThat(workflowsOf(owner)).as("the workflows of the owner").isEqualTo(1);
	}

	/**
	 * 2 makes at the same time can both see a free name, so only the database keeps the names unique. The test writes a
	 * copy of the stored workflow with another key directly.
	 */
	@Test
	void theDatabaseRefusesASecondWorkflowWhenItHasTheOwnerAndTheNameOfAStoredWorkflow() {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), named("Sync Copy")));
		Document copy = mongo.getCollection(WORKFLOWS).find(new Document("_id", key)).first();
		assertThat(copy).as("the stored workflow").isNotNull();
		copy.put("_id", "copy-" + UUID.randomUUID());

		assertThatExceptionOfType(MongoWriteException.class)
			.isThrownBy(() -> mongo.getCollection(WORKFLOWS).insertOne(copy))
			.satisfies(refusal -> assertThat(refusal.getError().getCategory()).isEqualTo(ErrorCategory.DUPLICATE_KEY));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "text/plain", "application/xml" })
	void makeGivesStatus415AndKeepsNothingWhenTheMediaTypeIsNotJson(String mediaType) {
		LoggedInUser sender = aMember();

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), mediaType,
				named("Sync Tickets").getBytes(StandardCharsets.UTF_8));

		LoginRequests.assertProblem(make, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	@Test
	void makeGivesCreatedWhenTheMediaTypeIsJsonWithACharacterSet() {
		MvcTestResult make = WorkflowRequests.make(mvc, aMember().sessionJwt(), "application/json;charset=UTF-8",
				named("Sync Tickets").getBytes(StandardCharsets.UTF_8));

		WorkflowRequests.keyOf(make);
	}

	@Test
	void makeGivesCreatedWhenTheBodyHas5Mb() {
		LoggedInUser sender = aMember();

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), WorkflowFixture.ofSize(LIMIT_BYTES));

		WorkflowRequests.keyOf(make);
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isEqualTo(1);
	}

	@Test
	void makeGivesStatus413AndKeepsNothingWhenTheBodyIsOneByteLargerThan5Mb() {
		LoggedInUser sender = aMember();

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), WorkflowFixture.ofSize(LIMIT_BYTES + 1));

		LoginRequests.assertProblem(make, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	/**
	 * A list of 2,500,000 small numbers has 2 bytes for each number in JSON. MongoDB keeps the index and the value of
	 * each number, so the workflow has approximately 32 MB there, and a document of MongoDB has 16 MB or less.
	 */
	@Test
	void makeGivesStatus413AndKeepsNothingWhenTheWorkflowIsTooLargeForTheDatabase() {
		LoggedInUser sender = aMember();
		byte[] body = WorkflowFixture.withRequestBody("[" + "1,".repeat(2_499_999) + "1]")
			.getBytes(StandardCharsets.UTF_8);
		assertThat(body.length).as("the size of the body").isLessThan(LIMIT_BYTES);

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), body);

		LoginRequests.assertProblem(make, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	/**
	 * The web layer of Spring writes the full text of each response body to the log at the level TRACE, and only its
	 * first 100 characters at DEBUG. The test sends a make that core keeps, a make with the same name, a make with an
	 * error, and a read.
	 */
	@Test
	void makeAndReadShowNoValueOfANodeInTheLogWhenTheWebLogIsAtTraceAndTheDataAccessAndCoreLogsAreAtDebug(
			CapturedOutput output) {
		LoggedInUser owner = aMember();
		String marker = marker();
		ObjectNode workflow = WorkflowFixture.withNode("request_1", """
				{ "type": "request", "name": "MARKER", "method": "POST", "url": "https://api.example.com/MARKER",
				  "request": { "query": { "state": "MARKER" }, "header": { "X-Api-Key": "MARKER" },
				    "body": { "text": "MARKER" } } }
				""".replace("MARKER", marker));
		ObjectNode incorrect = workflow.deepCopy();
		((ObjectNode) incorrect.at("/draft/nodes/request_1")).put("colour", marker);

		MvcTestResult read = withTheLogsAtTraceAndDebug(() -> {
			MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString());
			String key = WorkflowRequests.keyOf(make);
			LoginRequests.assertProblem(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()),
					HttpStatus.CONFLICT, NAME_IN_USE);
			MvcTestResult refused = WorkflowRequests.make(mvc, owner.sessionJwt(), incorrect.toString());
			LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, "invalid-workflow");
			assertThat(refused).bodyText().doesNotContain(marker);
			return WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		});

		assertThat(read).as("the read of the owner").hasStatusOk();
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/**
	 * The database refuses the workflow name of the test with a rule of the collection. The text of that refusal holds
	 * the refused name, which is also a value of the node.
	 */
	@Test
	void makeGivesStatus500WithoutAValueInTheResponseAndInTheLogWhenTheDatabaseRefusesTheWorkflow(
			CapturedOutput output) {
		LoggedInUser sender = aMember();
		WorkflowRequests.keyOf(WorkflowRequests.make(mvc, aMember().sessionJwt(), named("Sync Tickets")));
		String marker = marker();
		ObjectNode workflow = WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": { "text": "MARKER" } } }
				""".replace("MARKER", marker)).put("name", marker);

		MvcTestResult make;
		setRuleOfTheCollection(new Document("name", new Document("$ne", marker)));
		try {
			make = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow.toString());
		}
		finally {
			setRuleOfTheCollection(new Document());
		}

		LoginRequests.assertProblem(make, HttpStatus.INTERNAL_SERVER_ERROR, "make-failed");
		assertThat(make).bodyText().doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	/** MongoDB refuses each document of the workflows that does not match the rule; an empty rule permits each one. */
	private void setRuleOfTheCollection(Document rule) {
		mongo.getDb().runCommand(new Document("collMod", WORKFLOWS).append("validator", rule));
	}

	/**
	 * Runs the action with the log of the web layer at the level TRACE and the logs of the data access of Spring and of
	 * core at the level DEBUG, as an operator can set them, and sets the levels of before again after the action.
	 */
	private static <T> T withTheLogsAtTraceAndDebug(Supplier<T> action) {
		Map<String, LogLevel> levels = new LinkedHashMap<>();
		levels.put(WEB_LOGGER, LogLevel.TRACE);
		DEBUG_LOGGERS.forEach(logger -> levels.put(logger, LogLevel.DEBUG));
		LoggingSystem logging = LoggingSystem.get(WorkflowMakeIntegrationTest.class.getClassLoader());
		Map<String, LogLevel> configured = new LinkedHashMap<>();
		levels.keySet().forEach(logger -> configured.put(logger,
				logging.getLoggerConfiguration(logger).getConfiguredLevel()));
		try {
			levels.forEach(logging::setLogLevel);
			levels.forEach((logger, level) -> assertThat(logging.getLoggerConfiguration(logger).getEffectiveLevel())
				.as("the level of the log %s", logger).isEqualTo(level));
			return action.get();
		}
		finally {
			configured.forEach(logging::setLogLevel);
		}
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private long workflowsOf(LoggedInUser owner) {
		return mongo.getCollection(WORKFLOWS).countDocuments(new Document("owner", owner.userId()));
	}

	/** A correct workflow with the name. */
	private static String named(String name) {
		return WorkflowFixture.withNode("request_1", REQUEST).put("name", name).toString();
	}

	private static String withTheTimeLimit(String seconds) {
		return """
				{ "type": "request", "timeoutSeconds": %s, "method": "GET", "url": "https://api.example.com/tickets" }
				""".formatted(seconds);
	}

	/** A workflow without an error: a raw request, and then a loop over its response that holds no node. */
	private static ObjectNode withAnEmptyLoop() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("request_1", REQUEST);
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#request_1.rs.body.$.result[*]}\" }");
		return WorkflowFixture.withNodes(nodes);
	}

	/** A text that occurs in no other place. */
	private static String marker() {
		return "Marker" + UUID.randomUUID().toString().replace("-", "");
	}

}
