package io.opencelium.core.trigger.request;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.SilentTransport;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An OpenCelium user starts a workflow with {@code POST /api/workflows/{key}/runs}, a request without a body.
 * <ul>
 * <li>With the access level {@code execute} or a higher one, the sender gets the status code 201 and the run record: the
 * run ID, the workflow with its name of the last save, the username of the sender, the time of the request, the latest
 * start time 60 minutes later, and the state {@code waiting}. The revision number of the workflow is {@code null}, because
 * core reads the version that the run uses at the turn of the run. The start of the flow and the states of the nodes are
 * {@code null}, because the engine did not examine the workflow yet. The stop is {@code null} too. The sender needs no role
 * and no access to the connectors of the workflow.</li>
 * <li>With only {@code view}, the sender gets the status code 403 and {@code access-denied}.</li>
 * <li>Without access, the sender gets the status code 404 and {@code workflow-not-found}, the same response as for a
 * workflow key that no workflow has. A workflow of another tenant does not exist.</li>
 * <li>A sender that was deleted after its login gets the status code 401, also when an ACL entry for everyone gives
 * {@code execute}.</li>
 * <li>A sender who is not the owner and whose session JWT has the role {@code ADMIN} gets the status code 403 and
 * {@code access-denied} when the stored sender is locked or lost that role, also with an ACL entry. The owner starts its
 * workflow without the role.</li>
 * <li>When the database cannot keep the run record, the sender gets the status code 500 and {@code start-failed}.</li>
 * </ul>
 * A refused start keeps no run record. The OpenCelium users have the role {@code MEMBER}, if a test does not say another
 * role. The engine gets no job message, so each run waits. The clock of the application stands still.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunStartIntegrationTest {

	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	private static final SilentTransport TRANSPORT = new SilentTransport();

	private static final String NOT_FOUND = "workflow-not-found";

	private static final String LOCK = "{\"locked\": true}";

	private static final String NO_ADMIN_ROLE = "{\"roles\": [\"MEMBER\"]}";

	/** A raw request with only its necessary fields. */
	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunStartIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	/** The transport to an engine that never gets a job message, so each run waits. */
	@TestBean
	JobMessageTransport jobMessageTransport;

	static JobMessageTransport jobMessageTransport() {
		return TRANSPORT;
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeEach
	void removeEachRun() {
		StoredRuns.removeEach(mongo);
	}

	/** 128 random bits need at least 25 characters, also in a form that uses each letter and each digit. */
	@Test
	void startGivesStatus201AndTheWaitingRunRecordWhenTheOwnerStartsAWorkflowWithEachNodeType() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String key = make(owner, WorkflowFixture.withEachNodeType(connector));

		MvcTestResult start = RunRequests.start(mvc, owner.sessionJwt(), key);

		assertThat(start).hasStatus(HttpStatus.CREATED).hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(WorkflowRequests.fieldsOf(start))
			.containsOnlyKeys("run", "workflow", "startedBy", "requestedAt", "startBefore", "state", "startedAt",
					"endedAt", "stop", "restarts", "nodes", "errors", "waitReason")
			.containsEntry("workflow", workflowWithoutARevision(key, "Sync tickets to CMDB"))
			.containsEntry("startedBy", startedBy(owner))
			.containsEntry("requestedAt", "2030-01-02T02:00:00Z")
			.containsEntry("startBefore", "2030-01-02T03:00:00Z")
			.containsEntry("state", "waiting")
			.containsEntry("startedAt", null)
			.containsEntry("nodes", null)
			.containsEntry("endedAt", null)
			.containsEntry("stop", null)
			.containsEntry("restarts", 0)
			.containsEntry("errors", List.of())
			.containsEntry("waitReason", null);
		assertThat(RunRequests.runOf(start)).as("the run ID").matches("[a-z0-9]{25,}");
	}

	@ParameterizedTest(name = "for everyone: {0}, {1}")
	@CsvSource({ "false, execute", "false, edit", "false, delete", "false, admin", "true, execute", "true, edit",
			"true, delete" })
	void startGivesAWaitingRunWithTheUsernameOfTheSenderWhenAnAclEntryGivesExecuteOrHigher(boolean everyone,
			String level) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String key = make(owner, aWorkflow());
		share(owner, key, everyone ? null : sender, level);

		MvcTestResult start = RunRequests.start(mvc, sender.sessionJwt(), key);

		assertWaitingRunOf(start, sender, key);
	}

	/** The connector does not exist for the sender, who has only {@code execute} on the workflow. */
	@Test
	void startGivesAWaitingRunWhenTheSenderHasNoAccessToTheConnectorsOfTheWorkflow() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String key = make(owner, WorkflowFixture.withNode("getTickets_1", """
				{ "type": "operation", "connector": "CONNECTOR", "operation": "getTickets", "method": "GET",
				  "url": "{url}/tickets" }
				""".replace("CONNECTOR", connector)));
		share(owner, key, sender, "execute");
		LoginRequests.assertProblem(ConnectorRequests.read(mvc, sender.sessionJwt(), connector), HttpStatus.NOT_FOUND,
				"connector-not-found");

		MvcTestResult start = RunRequests.start(mvc, sender.sessionJwt(), key);

		assertWaitingRunOf(start, sender, key);
		TRANSPORT.awaitTheJobMessageOf(RunRequests.runOf(start));
		MvcTestResult read = RunRequests.read(mvc, sender.sessionJwt(), RunRequests.runOf(start));
		assertThat(read).as("the read of the run after the checks").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read of the run after the checks")
			.containsEntry("startedBy", startedBy(sender))
			.containsEntry("state", "waiting")
			.containsEntry("errors", List.of());
	}

	/** The workflow has no ACL entry, so only the role {@code ADMIN} gives the sender the access. */
	@Test
	void startGivesAWaitingRunWhenTheTenantAdminStartsTheWorkflowOfAnotherOwner() {
		LoggedInUser admin = anAdmin();
		String key = make(aMember(), aWorkflow());

		MvcTestResult start = RunRequests.start(mvc, admin.sessionJwt(), key);

		assertWaitingRunOf(start, admin, key);
	}

	@Test
	void startAndReadNeedNoRoleWhenAnAclEntryGivesExecute() {
		LoggedInUser owner = aMember();
		LoggedInUser withoutARole = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);
		String key = make(owner, aWorkflow());
		share(owner, key, withoutARole, "execute");

		MvcTestResult start = RunRequests.start(mvc, withoutARole.sessionJwt(), key);

		assertWaitingRunOf(start, withoutARole, key);
		assertThat(RunRequests.read(mvc, withoutARole.sessionJwt(), RunRequests.runOf(start)))
			.as("the read of the run").hasStatusOk();
	}

	/** The run waits also after its turn, because the engine never gets its job message. */
	@Test
	void startGivesTheNameOfTheLastSaveAndALaterReadItsRevisionWhenTheWorkflowHasAChange() {
		LoggedInUser owner = aMember();
		String key = make(owner, aWorkflow());
		assertThat(WorkflowRequests.change(mvc, owner.sessionJwt(), key, "\"1\"",
				aWorkflow().put("name", "Sync orders").toString()))
			.as("the change of the workflow").hasStatusOk();

		MvcTestResult start = RunRequests.start(mvc, owner.sessionJwt(), key);

		assertThat(start).hasStatus(HttpStatus.CREATED);
		assertThat(WorkflowRequests.fieldsOf(start)).as("the run record of the start")
			.containsEntry("workflow", workflowWithoutARevision(key, "Sync orders"));
		TRANSPORT.awaitTheJobMessageOf(RunRequests.runOf(start));
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, RunRequests.runOf(start))).as("the run record after the turn")
			.containsEntry("state", "waiting")
			.containsEntry("workflow", Map.of("key", key, "name", "Sync orders", "revision", 2));
	}

	@Test
	void startGivesANewRunForEachRequestWhenTheOwnerStartsTheWorkflowTwice() {
		LoggedInUser owner = aMember();
		String key = make(owner, aWorkflow());

		String first = RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), key));
		String second = RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), key));

		assertThat(second).as("the second run ID").isNotEqualTo(first);
		for (String run : List.of(first, second)) {
			MvcTestResult read = RunRequests.read(mvc, owner.sessionJwt(), run);
			assertThat(read).as("the read of the run").hasStatusOk();
			assertThat(WorkflowRequests.fieldsOf(read)).containsEntry("run", run).containsEntry("state", "waiting");
		}
	}

	@ParameterizedTest(name = "for everyone: {0}")
	@ValueSource(booleans = { false, true })
	void startGivesAccessDeniedAndKeepsNoRunWhenTheSenderHasOnlyView(boolean everyone) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String key = make(owner, aWorkflow());
		share(owner, key, everyone ? null : reader, "view");

		MvcTestResult start = RunRequests.start(mvc, reader.sessionJwt(), key);

		LoginRequests.assertProblem(start, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isZero();
	}

	/** The owner deletes the workflow after the first start, so the 2 responses for 1 key can be equal in each byte. */
	@Test
	void startGivesTheResponseOfAnUnknownKeyAndKeepsNoRunWhenTheSenderHasNoAccess() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String key = make(owner, aWorkflow());

		MvcTestResult withoutAccess = RunRequests.start(mvc, other.sessionJwt(), key);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), key)).as("the delete of the owner")
			.hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult ofAnUnknownKey = RunRequests.start(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isZero();
	}

	/** The test moves the stored workflow to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void startGivesWorkflowNotFoundToTheOwnerAndTheTenantAdminWhenTheWorkflowBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		String key = make(owner, aWorkflow());
		StoredWorkflows.setField(mongo, key, "tenantId", "another-tenant");

		MvcTestResult startOfTheOwner = RunRequests.start(mvc, owner.sessionJwt(), key);
		MvcTestResult startOfTheAdmin = RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);

		LoginRequests.assertProblem(startOfTheOwner, HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(startOfTheAdmin, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isZero();
	}

	/** The session JWT stays valid after the delete, and the ACL entry for everyone still gives {@code execute}. */
	@Test
	void startGivesStatus401WithoutABodyAndKeepsNoRunWhenTheSenderWasDeletedAfterItsLogin() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String key = make(owner, aWorkflow());
		share(owner, key, null, "execute");
		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), sender.userId()))
			.as("the delete of the sender").hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult start = RunRequests.start(mvc, sender.sessionJwt(), key);

		assertThat(start).hasStatus(HttpStatus.UNAUTHORIZED).bodyText().isEmpty();
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isZero();
	}

	/** The session JWT of the sender has the role {@code ADMIN} until it expires. */
	@ParameterizedTest(name = "the change of the sender: {0}, an ACL entry with execute: {1}")
	@MethodSource("changesOfATenantAdmin")
	void startGivesAccessDeniedAndKeepsNoRunWhenOnlyTheSessionJwtHasTheRoleAdmin(String changeOfTheSender,
			boolean shared) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = anAdmin();
		String key = make(owner, aWorkflow());
		if (shared) {
			share(owner, key, sender, "execute");
		}
		change(sender, changeOfTheSender);

		MvcTestResult start = RunRequests.start(mvc, sender.sessionJwt(), key);

		LoginRequests.assertProblem(start, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isZero();
	}

	static Stream<Arguments> changesOfATenantAdmin() {
		return Stream.of(LOCK, NO_ADMIN_ROLE)
			.flatMap(change -> Stream.of(false, true).map(shared -> arguments(change, shared)));
	}

	/** The access level of the owner does not come from a role. */
	@Test
	void startGivesAWaitingRunWhenTheSenderIsTheOwnerAndOnlyItsSessionJwtHasTheRoleAdmin() {
		LoggedInUser owner = anAdmin();
		String key = make(owner, aWorkflow());
		change(owner, NO_ADMIN_ROLE);

		MvcTestResult start = RunRequests.start(mvc, owner.sessionJwt(), key);

		assertWaitingRunOf(start, owner, key);
	}

	/** The first start makes the collection, and a rule of the collection then refuses the second run record. */
	@Test
	void startGivesStartFailedAndKeepsNoRunWhenTheDatabaseRefusesTheRunRecord() {
		LoggedInUser owner = aMember();
		String key = make(owner, aWorkflow());
		TRANSPORT.awaitTheJobMessageOf(RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), key)));

		MvcTestResult start;
		StoredRuns.refuseEachWrite(mongo, true);
		try {
			start = RunRequests.start(mvc, owner.sessionJwt(), key);
		}
		finally {
			StoredRuns.refuseEachWrite(mongo, false);
		}

		LoginRequests.assertProblem(start, HttpStatus.INTERNAL_SERVER_ERROR, "start-failed");
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(1L);
	}

	/** The start has the status code 201 and a waiting run of the workflow, and it names the sender. */
	private void assertWaitingRunOf(MvcTestResult start, LoggedInUser sender, String key) {
		assertThat(start).as("the start").hasStatus(HttpStatus.CREATED);
		assertThat(WorkflowRequests.fieldsOf(start)).as("the run record of the start")
			.containsEntry("startedBy", startedBy(sender))
			.containsEntry("state", "waiting")
			.containsEntry("endedAt", null)
			.containsEntry("errors", List.of());
		assertThat(start).bodyJson().extractingPath("$.workflow.key").isEqualTo(key);
	}

	/** The workflow in the run record of a run without a turn: the revision number is there, and it has no value. */
	private static Map<String, Object> workflowWithoutARevision(String key, String name) {
		Map<String, Object> workflow = new HashMap<>(Map.of("key", key, "name", name));
		workflow.put("revision", null);
		return workflow;
	}

	private Map<String, Object> startedBy(LoggedInUser sender) {
		return Map.of("kind", "user", "username", LoginRequests.usernameOf(mongo, sender));
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	/** The owner gives the access level to 1 OpenCelium user, or to each one when {@code user} is {@code null}. */
	private void share(LoggedInUser owner, String key, LoggedInUser user, String level) {
		String body = user == null ? InvokerRequests.shareWithEveryoneBody(level)
				: InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), key, body)).as("the share of the workflow")
			.hasStatusOk();
	}

	/** A correct workflow with 1 raw request. */
	private static ObjectNode aWorkflow() {
		return WorkflowFixture.withNode("request_1", REQUEST);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** A new OpenCelium user with the role {@code ADMIN}, a tenant admin, logged in. */
	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	/** Changes the OpenCelium user as the default admin, after its login, so that its session JWT stays as it is. */
	private void change(LoggedInUser user, String body) {
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId(), body))
			.as("the change of the OpenCelium user")
			.hasStatusOk();
	}

}
