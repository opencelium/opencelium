package io.opencelium.core.trigger.request;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.mongodb.client.model.UpdateOptions;
import org.bson.Document;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunReports;
import io.opencelium.core.authz.Roles;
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
import io.opencelium.core.testsupport.fake.SilentTransport;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An OpenCelium user stops a run with {@code POST /api/runs/{run}/stop}, a request without a body. The access level on the
 * workflow of the run decides if the sender can do it.
 * <ul>
 * <li>With the access level {@code execute} or a higher one, the sender gets the status code 202, and the run record shows
 * its username, also after an admin deletes the sender. The sender needs no role.</li>
 * <li>With only {@code view}, the sender gets the status code 403 and {@code access-denied}.</li>
 * <li>Without access, the sender gets the status code 404 and {@code run-not-found}, the same response as for a run ID that
 * no run has. After the delete of the workflow, its runs do not exist. A run of another tenant does not exist.</li>
 * <li>A run that ended gives the status code 409 and {@code run-ended}, but only to a sender with {@code execute} or
 * higher.</li>
 * <li>A sender that was deleted after its login gets the status code 401, also when an ACL entry for everyone gives
 * {@code execute}.</li>
 * <li>A sender who is not the owner and whose session JWT has the role {@code ADMIN} gets the status code 403 and
 * {@code access-denied} when the stored sender is locked or lost that role, also with an ACL entry. The owner stops its run
 * without the role.</li>
 * </ul>
 * After a refused stop, the run record has no stop, and the engine gets no stop. The OpenCelium users have the role
 * {@code MEMBER}, if a test does not say another role. Each run had its turn before its stop. The engine gets no message, so
 * the run still waits, and it keeps its place until the end of the class. The installation has a place for each of these runs.
 * The clock of the application stands still.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunStopAccessIntegrationTest {

	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	private static final SilentTransport TRANSPORT = new SilentTransport();

	private static final Duration LONGEST_WAY_OF_A_STOP = Duration.ofSeconds(5);

	private static final String NOT_FOUND = "run-not-found";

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
		LocalMongo.register(registry, RunStopAccessIntegrationTest.class, () -> dataDir);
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

	/** The run records, as the engine reports to them. */
	@Autowired
	RunReports reports;

	/** The class starts more runs than the default number of places. */
	@BeforeEach
	void giveEachRunAPlace() {
		mongo.getCollection("settings")
			.updateOne(new Document("_id", "installation"),
					new Document("$set", new Document("runs.max-parallel", 100)), new UpdateOptions().upsert(true));
	}

	@ParameterizedTest(name = "for everyone: {0}, {1}")
	@CsvSource({ "false, execute", "false, edit", "false, delete", "false, admin", "true, execute", "true, edit",
			"true, delete" })
	void stopGivesTheRunWithTheUsernameOfTheSenderWhenAnAclEntryGivesExecuteOrHigher(boolean everyone, String level) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String key = make(owner);
		share(owner, key, everyone ? null : sender, level);
		String run = start(owner, key);

		assertStoppedBy(sender, run, stop(sender, run));
	}

	@Test
	void stopGivesTheRunWithTheUsernameOfTheSenderWhenTheSenderHasNoRoleAndAnAclEntryGivesExecute() {
		LoggedInUser owner = aMember();
		LoggedInUser withoutARole = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);
		String key = make(owner);
		share(owner, key, withoutARole, "execute");
		String run = start(owner, key);

		assertStoppedBy(withoutARole, run, stop(withoutARole, run));
	}

	/** The workflow has no ACL entry, so only the role {@code ADMIN} gives the sender the access. */
	@Test
	void stopGivesTheRunWithTheUsernameOfTheSenderWhenTheTenantAdminStopsTheRunOfAnotherOwner() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		String run = start(owner, make(owner));

		assertStoppedBy(admin, run, stop(admin, run));
	}

	/** The access level of the owner does not come from a role. */
	@Test
	void stopGivesTheRunWithTheUsernameOfTheSenderWhenTheSenderIsTheOwnerAndOnlyItsSessionJwtHasTheRoleAdmin() {
		LoggedInUser owner = anAdmin();
		String run = start(owner, make(owner));
		change(owner, NO_ADMIN_ROLE);

		assertStoppedBy(owner, run, stop(owner, run));
	}

	@Test
	void readGivesTheUsernameOfTheStopWhenAnAdminDeletedTheSenderAfterTheStop() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String username = LoginRequests.usernameOf(mongo, sender);
		String key = make(owner);
		share(owner, key, sender, "execute");
		String run = start(owner, key);
		assertThat(stop(sender, run)).as("the stop").hasStatus(HttpStatus.ACCEPTED);

		delete(sender);

		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the delete of the sender")
			.containsEntry("stop", Map.of("username", username, "requestedAt", "2030-01-02T02:00:00Z"));
	}

	@ParameterizedTest(name = "for everyone: {0}")
	@ValueSource(booleans = { false, true })
	void stopGivesAccessDeniedWhenTheSenderHasOnlyView(boolean everyone) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String key = make(owner);
		share(owner, key, everyone ? null : reader, "view");
		String run = start(owner, key);

		MvcTestResult stop = stop(reader, run);

		LoginRequests.assertProblem(stop, HttpStatus.FORBIDDEN, "access-denied");
		assertNotStopped(run);
	}

	/** The test removes the run record after the first stop, so the 2 responses for 1 run ID can be equal. */
	@Test
	void stopGivesTheResponseOfAnUnknownRunWhenTheSenderHasNoAccessToTheWorkflow() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String run = start(owner, make(owner));

		MvcTestResult withoutAccess = stop(other, run);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertNotStopped(run);
		StoredRuns.remove(mongo, run);
		MvcTestResult ofAnUnknownRun = stop(other, run);
		LoginRequests.assertProblem(ofAnUnknownRun, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownRun));
	}

	@Test
	void stopGivesRunNotFoundToTheOwnerAndTheTenantAdminWhenTheWorkflowIsDeleted() {
		LoggedInUser owner = aMember();
		String key = make(owner);
		String run = start(owner, key);
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), key)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);

		LoginRequests.assertProblem(stop(owner, run), HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(stop(anAdmin(), run), HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(TRANSPORT.stops()).as("the stops that the engine gets").doesNotContain(run);
	}

	/**
	 * The test moves only the run record to another tenant, because the self-host mode has only 1 tenant. The workflow
	 * stays in the current tenant, so its access levels do not hide the run.
	 */
	@Test
	void stopGivesRunNotFoundToTheOwnerAndTheTenantAdminWhenTheRunBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		String run = start(owner, make(owner));
		StoredRuns.moveToAnotherTenant(mongo, run);

		LoginRequests.assertProblem(stop(owner, run), HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(stop(anAdmin(), run), HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(TRANSPORT.stops()).as("the stops that the engine gets").doesNotContain(run);
	}

	/** The test reports the end of the run as the engine does for a run whose latest start time came before its start. */
	@ParameterizedTest(name = "the access level {0}")
	@CsvSource({ "execute, 409, run-ended", "view, 403, access-denied", "none, 404, run-not-found" })
	void stopGivesRunEndedOnlyToASenderWithExecuteWhenTheRunIsFailed(String level, int statusCode, String code) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String key = make(owner);
		if (!level.equals("none")) {
			share(owner, key, sender, level);
		}
		String run = start(owner, key);
		reports.runEnded(new RunEndReport(run, RunEndState.FAILED,
				List.of(new ReportedError(null, null, "start-too-late", null, "The run did not start in time.")),
				List.of("request_1")));
		RunRequests.awaitTheEnd(mvc, run);

		MvcTestResult stop = stop(sender, run);

		LoginRequests.assertProblem(stop, HttpStatus.valueOf(statusCode), code);
		assertNotStopped(run);
	}

	/** The session JWT stays valid after the delete, and the ACL entry for everyone still gives {@code execute}. */
	@Test
	void stopGivesStatus401WithoutABodyWhenTheSenderWasDeletedAfterItsLogin() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String key = make(owner);
		share(owner, key, null, "execute");
		String run = start(owner, key);
		delete(sender);

		MvcTestResult stop = stop(sender, run);

		assertThat(stop).hasStatus(HttpStatus.UNAUTHORIZED).containsHeader(HttpHeaders.WWW_AUTHENTICATE);
		assertThat(stop).bodyText().isEmpty();
		assertNotStopped(run);
	}

	/** The session JWT of the sender has the role {@code ADMIN} until it expires. */
	@ParameterizedTest(name = "the change of the sender: {0}, an ACL entry with execute: {1}")
	@MethodSource("changesOfATenantAdmin")
	void stopGivesAccessDeniedWhenOnlyTheSessionJwtHasTheRoleAdmin(String changeOfTheSender, boolean shared) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = anAdmin();
		String key = make(owner);
		if (shared) {
			share(owner, key, sender, "execute");
		}
		String run = start(owner, key);
		change(sender, changeOfTheSender);

		MvcTestResult stop = stop(sender, run);

		LoginRequests.assertProblem(stop, HttpStatus.FORBIDDEN, "access-denied");
		assertNotStopped(run);
	}

	static Stream<Arguments> changesOfATenantAdmin() {
		return Stream.of(LOCK, NO_ADMIN_ROLE)
			.flatMap(change -> Stream.of(false, true).map(shared -> arguments(change, shared)));
	}

	/** The response and a later read show the stop of the sender at 02:00:00, and the engine gets the stop. */
	private void assertStoppedBy(LoggedInUser sender, String run, MvcTestResult stop) {
		Map<String, Object> expected = Map.of("username", LoginRequests.usernameOf(mongo, sender), "requestedAt",
				"2030-01-02T02:00:00Z");
		assertThat(stop).as("the stop").hasStatus(HttpStatus.ACCEPTED);
		assertThat(WorkflowRequests.fieldsOf(stop)).as("the run record of the stop")
			.containsEntry("run", run)
			.containsEntry("stop", expected);
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record of a later read")
			.containsEntry("stop", expected);
		await().atMost(LONGEST_WAY_OF_A_STOP)
			.untilAsserted(() -> assertThat(TRANSPORT.stops()).as("the stops that the engine gets").contains(run));
	}

	/** The run record has the field for the stop, and the field has no value. */
	private void assertNotStopped(String run) {
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the refused stop")
			.containsEntry("stop", null);
		assertThat(TRANSPORT.stops()).as("the stops that the engine gets").doesNotContain(run);
	}

	private MvcTestResult stop(LoggedInUser sender, String run) {
		return RunRequests.stop(mvc, sender.sessionJwt(), run);
	}

	/** Makes a workflow of the owner with 1 raw request, which core must keep, and gives its key. */
	private String make(LoggedInUser owner) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNode("request_1", REQUEST).toString()));
	}

	/** Starts the workflow, whose run waits, and gives the run ID after the turn of the run. */
	private String start(LoggedInUser owner, String key) {
		String run = RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), key));
		TRANSPORT.awaitTheJobMessageOf(run);
		return run;
	}

	/** The owner gives the access level to 1 OpenCelium user, or to each one when {@code user} is {@code null}. */
	private void share(LoggedInUser owner, String key, LoggedInUser user, String level) {
		String body = user == null ? InvokerRequests.shareWithEveryoneBody(level)
				: InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), key, body)).as("the share of the workflow")
			.hasStatusOk();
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

	/** Deletes the OpenCelium user as the default admin, after its login. */
	private void delete(LoggedInUser user) {
		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId()))
			.as("the delete of the OpenCelium user")
			.hasStatus(HttpStatus.NO_CONTENT);
	}

}
