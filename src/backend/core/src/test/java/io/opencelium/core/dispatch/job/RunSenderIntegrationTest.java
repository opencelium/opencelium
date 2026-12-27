package io.opencelium.core.dispatch.job;

import java.nio.file.Path;
import java.util.Map;

import org.json.JSONException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * Core examines the sender of a start again at the turn of the run, because an admin can lock a stolen account while its
 * runs wait.
 * <ul>
 * <li>A sender that is locked, that was deleted or that has a delete mark fails the run with {@code sender-locked}. The
 * error names no node, and the engine gets no job message. The owner of the workflow is another OpenCelium user without a
 * lock, so the run has no other error.</li>
 * <li>An owner who starts the own workflow is the sender and the owner of the run. A lock gives both errors then, because
 * the checks look for each error.</li>
 * <li>Only the state at the turn counts: a lock that ended before it has no effect.</li>
 * <li>A sender who lost its access level on the workflow keeps its waiting runs.</li>
 * </ul>
 * 2 other runs have the turns of core until the test lets them go, so the run waits during the change of its sender. The
 * workflow sends no request.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunSenderIntegrationTest {

	private static final String SENDER_LOCKED = """
			[ { "code": "sender-locked" } ]
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunSenderIntegrationTest.class, () -> dataDir);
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
	RecordedJobMessages jobMessages;

	private LoggedInUser owner;

	private LoggedInUser sender;

	private String workflow;

	@BeforeEach
	void makeAWorkflowThatTheSenderCanStartAndHoldTheTurns() {
		jobMessages.reset();
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		sender = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		workflow = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withoutARequest().toString()));
		share("execute");
		RunRequests.holdTheTurns(mvc, jobMessages);
	}

	@AfterEach
	void letTheTurnsGo() {
		jobMessages.letGo();
	}

	/** The states of a sender whose waiting runs do not start. */
	enum LockedSender {

		LOCKED,

		/** The role {@code ADMIN} gives no exception. */
		LOCKED_WITH_THE_ROLE_ADMIN,

		DELETED,

		/** As after a delete of the sender that stopped before its end. */
		WITH_A_DELETE_MARK

	}

	@ParameterizedTest
	@EnumSource
	void startFailsTheRunWithSenderLockedWhenTheSenderIsLockedOrDeletedDuringTheWait(LockedSender state)
			throws JSONException {
		String run = startAsTheSender();

		switch (state) {
			case LOCKED -> change(sender, "{\"locked\": true}");
			case LOCKED_WITH_THE_ROLE_ADMIN -> change(sender, "{\"locked\": true, \"roles\": [\"ADMIN\"]}");
			case DELETED -> assertThat(
					UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), sender.userId()))
				.as("the delete of the sender").hasStatus(HttpStatus.NO_CONTENT);
			case WITH_A_DELETE_MARK -> setADeleteMarkOnTheSender();
		}
		jobMessages.letGo();

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);
		RunAssertions.assertFailed(failed, SENDER_LOCKED);
		assertThat(failed).as("the run record").containsEntry("startedAt", null);
		assertThat(jobMessages.numberOf(run)).as("the job messages of the run").isZero();
	}

	@Test
	void startFailsTheRunWithSenderLockedAndThenOwnerLockedWhenTheOwnerStartedItAndIsLockedDuringTheWait() {
		String run = RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), workflow));

		change(owner, "{\"locked\": true}");
		jobMessages.letGo();

		assertThat(RunAssertions.errorsOfAFailed(RunRequests.awaitTheEnd(mvc, run))).as("the errors")
			.allSatisfy(error -> assertThat(error).containsOnlyKeys("code", "message"))
			.extracting(error -> error.get("code"))
			.containsExactly("sender-locked", "owner-locked");
		assertThat(jobMessages.numberOf(run)).as("the job messages of the run").isZero();
	}

	@Test
	void startGivesTheCompletedRunWhenTheAdminRemovesTheLockOfTheSenderBeforeTheTurn() {
		String run = startAsTheSender();

		change(sender, "{\"locked\": true}");
		change(sender, "{\"locked\": false}");
		jobMessages.letGo();

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", "completed");
	}

	@Test
	void startGivesTheCompletedRunWhenTheSenderLosesExecuteOnTheWorkflowDuringTheWait() {
		String run = startAsTheSender();

		share("none");
		jobMessages.letGo();

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", "completed");
	}

	/** Starts the workflow, whose run waits without a turn. Gives the run ID. */
	private String startAsTheSender() {
		return RunRequests.runOf(RunRequests.start(mvc, sender.sessionJwt(), workflow));
	}

	/** The owner gives the sender the access level on the workflow. */
	private void share(String level) {
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, sender), level)))
			.as("the share of the workflow").hasStatusOk();
	}

	/** Changes the OpenCelium user as the default admin of the setup. */
	private void change(LoggedInUser user, String body) {
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId(), body))
			.as("the change of the OpenCelium user").hasStatusOk();
	}

	/** Puts the delete mark of a tenant admin on the stored sender, as a stopped delete leaves it. */
	private void setADeleteMarkOnTheSender() {
		String admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN).userId();
		long marked = mongo.updateFirst(new Query(where("_id").is(sender.userId())),
				new Update().set("deleteMark", admin), UserDocument.class)
			.getModifiedCount();
		assertThat(marked).as("the OpenCelium users with a new delete mark").isEqualTo(1L);
	}

	/** Puts the record of the job messages between core and the transport of the application. */
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
