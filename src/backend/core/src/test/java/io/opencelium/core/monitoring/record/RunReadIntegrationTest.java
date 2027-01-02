package io.opencelium.core.monitoring.record;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

import io.opencelium.common.transport.CurrentRounds;
import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.NodeEndState;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RequestCounts;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunReports;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.SilentTransport;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An OpenCelium user reads a run record with {@code GET /api/runs/{run}}.
 * <ul>
 * <li>With the access level {@code view} or a higher one on the workflow of the run, the reader gets the status code 200
 * and the same fields as the response of the start, also after the delete of the sender. The run record also has the
 * revision number of the workflow at the turn of the run. A later change of the workflow does not change it.</li>
 * <li>Without access to the workflow, the reader gets the status code 404 and {@code run-not-found}, the same response as
 * for a run ID that no run has. The sender of the start has no access of its own. After the delete of the workflow, its
 * run records do not exist, also for the tenant admin. A run record of another tenant does not exist.</li>
 * <li>A stored run record that core cannot read gives the status code 500 and {@code read-failed}.</li>
 * </ul>
 * Each run had its turn before the read. The engine gets no job message, so the run still waits, and its run record has
 * only the fields of its start and the revision number. The clock of the application stands still, at a time with 9 digits
 * after the second: the database keeps only 3 of them.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunReadIntegrationTest {

	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00.123456789Z"));

	private static final SilentTransport TRANSPORT = new SilentTransport();

	private static final String NOT_FOUND = "run-not-found";

	/** A raw request with only its necessary fields. */
	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunReadIntegrationTest.class, () -> dataDir);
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

	@Autowired
	RunReports reports;

	@Test
	void readGivesTheFieldsOfTheStartWhenTheOwnerReadsItsRun() {
		LoggedInUser owner = aMember();
		String key = make(owner);
		MvcTestResult start = start(owner, key);

		MvcTestResult read = RunRequests.read(mvc, owner.sessionJwt(), RunRequests.runOf(start));

		assertThat(read).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(WorkflowRequests.fieldsOf(read)).isEqualTo(fieldsAfterTheTurnOf(start, key));
	}

	@ParameterizedTest(name = "for everyone: {0}, {1}")
	@CsvSource({ "false, view", "false, execute", "false, edit", "false, delete", "false, admin", "true, view",
			"true, execute", "true, edit", "true, delete" })
	void readGivesTheFieldsOfTheStartWhenAnAclEntryGivesViewOrHigherOnTheWorkflow(boolean everyone, String level) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String key = make(owner);
		share(owner, key, everyone ? null : reader, level);
		MvcTestResult start = start(owner, key);

		MvcTestResult read = RunRequests.read(mvc, reader.sessionJwt(), RunRequests.runOf(start));

		assertThat(read).hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).isEqualTo(fieldsAfterTheTurnOf(start, key));
	}

	/** The workflow has no ACL entry, so only the role {@code ADMIN} gives the reader the access. */
	@Test
	void readGivesTheFieldsOfTheStartWhenTheTenantAdminReadsTheRunOfAnotherOwner() {
		LoggedInUser owner = aMember();
		String key = make(owner);
		MvcTestResult start = start(owner, key);

		MvcTestResult read = RunRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				RunRequests.runOf(start));

		assertThat(read).hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).isEqualTo(fieldsAfterTheTurnOf(start, key));
	}

	/** The test removes the run record after the first read, so the 2 responses for 1 run ID can be equal. */
	@Test
	void readGivesTheResponseOfAnUnknownRunWhenTheReaderHasNoAccessToTheWorkflow() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String run = RunRequests.runOf(start(owner, make(owner)));

		MvcTestResult withoutAccess = RunRequests.read(mvc, other.sessionJwt(), run);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, NOT_FOUND);
		StoredRuns.remove(mongo, run);
		MvcTestResult ofAnUnknownRun = RunRequests.read(mvc, other.sessionJwt(), run);
		LoginRequests.assertProblem(ofAnUnknownRun, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownRun));
	}

	@Test
	void readGivesRunNotFoundToTheSenderOfTheStartWhenTheOwnerRemovesItsAccess() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String key = make(owner);
		share(owner, key, sender, "execute");
		String run = RunRequests.runOf(start(sender, key));
		assertThat(RunRequests.read(mvc, sender.sessionJwt(), run)).as("the read with the access").hasStatusOk();

		share(owner, key, sender, "none");

		LoginRequests.assertProblem(RunRequests.read(mvc, sender.sessionJwt(), run), HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(RunRequests.read(mvc, owner.sessionJwt(), run)).as("the read of the owner").hasStatusOk();
	}

	@Test
	void readGivesRunNotFoundToTheOwnerAndTheTenantAdminWhenTheWorkflowIsDeleted() {
		LoggedInUser owner = aMember();
		String key = make(owner);
		String run = RunRequests.runOf(start(owner, key));
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), key)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult readOfTheOwner = RunRequests.read(mvc, owner.sessionJwt(), run);
		MvcTestResult readOfTheAdmin = RunRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run);

		LoginRequests.assertProblem(readOfTheOwner, HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(readOfTheAdmin, HttpStatus.NOT_FOUND, NOT_FOUND);
	}

	/**
	 * The test moves only the run record to another tenant, because the self-host mode has only 1 tenant. The workflow
	 * stays in the current tenant, so its access levels do not hide the run.
	 */
	@Test
	void readGivesRunNotFoundToTheOwnerAndTheTenantAdminWhenTheRunBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		String run = RunRequests.runOf(start(owner, make(owner)));
		StoredRuns.moveToAnotherTenant(mongo, run);

		MvcTestResult readOfTheOwner = RunRequests.read(mvc, owner.sessionJwt(), run);
		MvcTestResult readOfTheAdmin = RunRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run);

		LoginRequests.assertProblem(readOfTheOwner, HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(readOfTheAdmin, HttpStatus.NOT_FOUND, NOT_FOUND);
	}

	@Test
	void readGivesTheNameAndTheRevisionOfTheTurnWhenTheWorkflowChangesAfterTheTurn() {
		LoggedInUser owner = aMember();
		String key = make(owner);
		String run = RunRequests.runOf(start(owner, key));
		assertThat(WorkflowRequests.change(mvc, owner.sessionJwt(), key, "\"1\"",
				aWorkflow().put("name", "Sync orders").toString()))
			.as("the change of the workflow").hasStatusOk();

		MvcTestResult read = RunRequests.read(mvc, owner.sessionJwt(), run);

		assertThat(read).hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read))
			.containsEntry("workflow", Map.of("key", key, "name", "Sync tickets", "revision", 1));
	}

	@Test
	void readGivesTheUsernameOfTheSenderWhenAnAdminDeletedTheSenderAfterTheStart() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String username = LoginRequests.usernameOf(mongo, sender);
		String key = make(owner);
		share(owner, key, sender, "execute");
		String run = RunRequests.runOf(start(sender, key));
		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), sender.userId()))
			.as("the delete of the sender").hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult read = RunRequests.read(mvc, owner.sessionJwt(), run);

		assertThat(read).hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read))
			.containsEntry("startedBy", Map.of("kind", "user", "username", username));
	}

	@Test
	void readGivesReadFailedWhenTheStoredRunRecordIsDamaged() {
		LoggedInUser owner = aMember();
		String run = RunRequests.runOf(start(owner, make(owner)));
		StoredRuns.damageTheTimes(mongo, run);

		MvcTestResult read = RunRequests.read(mvc, owner.sessionJwt(), run);

		LoginRequests.assertProblem(read, HttpStatus.INTERNAL_SERVER_ERROR, "read-failed");
	}

	@Test
	void readGivesTheRequestsOfTheNodeAndTheRequestAndTheElementOfItsErrorsWhenTheReaderHasOnlyView() {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String key = make(owner);
		share(owner, key, reader, "view");
		String run = RunRequests.runOf(start(owner, key));
		reports.runStarted(run, List.of("request_1"));
		reports.nodeStarted(run, "request_1", CurrentRounds.NONE);
		reports.nodeEnded(new NodeEndReport(run, "request_1", NodeEndState.FAILED, null, null, CurrentRounds.NONE, 0,
				new RequestCounts(4, 2, 2)));
		reports.runEnded(new RunEndReport(run, RunEndState.COMPLETED, List.of(),
				List.of(aFailedRequest("status-code", 404, 1, null), aFailedRequest("element-too-large", null, 2, 57)),
				List.of()));
		RunRequests.awaitTheEnd(mvc, run);

		MvcTestResult read = RunRequests.read(mvc, reader.sessionJwt(), run);

		assertThat(read).hasStatusOk();
		assertThat(RunAssertions.nodesOf(WorkflowRequests.fieldsOf(read)).get("request_1")).as("the node")
			.containsOnlyKeys("state", "startedAt", "endedAt", "requests")
			.containsEntry("state", "failed")
			.containsEntry("requests", Map.of("total", 4, "done", 2, "failed", 2));
		assertThat(RunAssertions.errorsOf(WorkflowRequests.fieldsOf(read))).as("the errors")
			.containsExactly(
					Map.of("alias", "request_1", "path", "/draft/nodes/request_1", "code", "status-code", "statusCode", 404,
							"message", "An error of the test.", "request", 1),
					Map.of("alias", "request_1", "path", "/draft/nodes/request_1", "code", "element-too-large", "message",
							"An error of the test.", "request", 2, "element", 57));
	}

	private static ReportedError aFailedRequest(String code, @Nullable Integer statusCode, int request,
			@Nullable Integer element) {
		return new ReportedError("request_1", "/draft/nodes/request_1", code, null, null, null, null, null, statusCode,
				null, "An error of the test.", List.of(), request, element);
	}

	/** Makes a workflow of the owner with the workflow name {@code Sync tickets}, and gives its key. */
	private String make(LoggedInUser owner) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), aWorkflow().toString()));
	}

	/** Starts the workflow, which must give a run, and gives the response after the turn of the run. */
	private MvcTestResult start(LoggedInUser sender, String key) {
		MvcTestResult start = RunRequests.start(mvc, sender.sessionJwt(), key);
		TRANSPORT.awaitTheJobMessageOf(RunRequests.runOf(start));
		return start;
	}

	/** The fields of the start, with the revision number that the turn gives the run record. */
	private static Map<String, Object> fieldsAfterTheTurnOf(MvcTestResult start, String key) {
		Map<String, Object> run = new HashMap<>(WorkflowRequests.fieldsOf(start));
		run.put("workflow", Map.of("key", key, "name", "Sync tickets", "revision", 1));
		return run;
	}

	/** The owner gives the access level to 1 OpenCelium user, or to each one when {@code user} is {@code null}. */
	private void share(LoggedInUser owner, String key, LoggedInUser user, String level) {
		String body = user == null ? InvokerRequests.shareWithEveryoneBody(level)
				: InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), key, body)).as("the share of the workflow")
			.hasStatusOk();
	}

	/** A correct workflow with 1 raw request and the workflow name {@code Sync tickets}. */
	private static ObjectNode aWorkflow() {
		return WorkflowFixture.withNode("request_1", REQUEST);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
