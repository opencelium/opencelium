package io.opencelium.core.dispatch.job;

import java.nio.file.Path;
import java.util.Map;

import org.json.JSONException;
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
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * A run uses the access levels that the owner of the workflow has in the database, whoever starts it.
 * <ul>
 * <li>{@code execute} on a connector is sufficient, also without an access level on its invoker.</li>
 * <li>The stored role {@code ADMIN} of the owner gives {@code execute} on each connector of the tenant. The roles in a
 * session JWT give nothing: not those of the owner, and not those of another sender. An access level of the sender on the
 * connector gives nothing either. A connector of another tenant and a deleted connector stay unknown.</li>
 * <li>A run of an owner that is locked, that has a delete mark or that does not exist fails with {@code owner-locked}. The
 * error names no node, and it comes together with the other errors.</li>
 * </ul>
 * The workflow with each node type has 2 connectors. The nodes {@code getTickets_1} and {@code updateTicket_1} have the
 * first one, and the node {@code createCI_1} has the second one.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunOwnerIntegrationTest {

	private static final String OWNER_LOCKED = """
			[ { "code": "owner-locked" } ]
			""";

	/** The error when the owner can use the first connector and not the second one. */
	private static final String THE_SECOND_CONNECTOR_IS_NOT_USABLE = """
			[ { "code": "connector-not-usable", "alias": "createCI_1", "path": "/draft/nodes/createCI_1/connector" } ]
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunOwnerIntegrationTest.class, () -> dataDir);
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

	/** The engine cannot open these bytes, and they name no run. So a run without an error of the checks sends no request. */
	@BeforeEach
	void giveTheEngineNoUsableBytes() {
		jobMessages.reset();
		jobMessages.changeEach(_ -> new byte[0]);
	}

	/**
	 * The owner has no access to the invoker of the 2 connectors. The first start shows that core examines the connectors:
	 * it names only the connector without {@code execute}.
	 */
	@Test
	void startGivesAWaitingRunWhenTheOwnerHasExecuteOnTheConnectorsAndCannotReadTheirInvoker() throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser connectorOwner = aMember();
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, connectorOwner);
		String first = ConnectorRequests.makeFromTheConnectorDesk(mvc, connectorOwner, invoker, "Desk Tickets");
		String second = ConnectorRequests.makeFromTheConnectorDesk(mvc, connectorOwner, invoker, "Desk Objects");
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", first, second);
		String key = make(owner, WorkflowFixture.withEachNodeType(first, second));
		assertThat(InvokerRequests.read(mvc, owner.sessionJwt(), invoker)).as("the read of the invoker by the owner")
			.hasStatus(HttpStatus.NOT_FOUND);
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "none", second);
		RunAssertions.assertFailed(RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key),
				THE_SECOND_CONNECTOR_IS_NOT_USABLE);
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", second);

		assertTheEngineGetsTheRunOf(owner, key);
	}

	/** The sender is a member, and the owner does not log in again, so only the database holds the role of the owner. */
	@Test
	void startGivesAWaitingRunWhenTheStoredOwnerHasTheRoleAdminAndNoAclEntryOnTheConnectors() throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String key = makeAWorkflowWithoutExecuteOnItsConnectors(owner, aMember());
		shareWorkflow(owner, key, sender);
		RunAssertions.assertFailed(RunRequests.startAndAwaitTheEnd(mvc, sender.sessionJwt(), key),
				RunAssertions.NO_CONNECTOR_IS_USABLE);
		change(owner, "{\"roles\": [\"ADMIN\", \"MEMBER\"]}");

		assertTheEngineGetsTheRunOf(sender, key);
		assertTheEngineGetsTheRunOf(owner, key);
	}

	/** The owner makes the workflow with its role {@code ADMIN}, and its session JWT keeps the role until it expires. */
	@Test
	void startNamesEachNodeWhenOnlyTheSessionJwtOfTheOwnerHasTheRoleAdmin() throws JSONException {
		LoggedInUser owner = anAdmin();
		LoggedInUser connectorOwner = aMember();
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, connectorOwner);
		String key = make(owner, WorkflowFixture.withEachNodeType(
				ConnectorRequests.makeFromTheConnectorDesk(mvc, connectorOwner, invoker, "Desk Tickets"),
				ConnectorRequests.makeFromTheConnectorDesk(mvc, connectorOwner, invoker, "Desk Objects")));
		change(owner, "{\"roles\": [\"MEMBER\"]}");

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key);

		RunAssertions.assertFailed(run, RunAssertions.NO_CONNECTOR_IS_USABLE);
	}

	/** The first sender owns the 2 connectors, and the second sender has admin on each resource of the tenant. */
	@Test
	void startNamesEachNodeWhenTheSenderCanUseTheConnectorsAndTheOwnerCannot() throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser connectorOwner = aMember();
		String key = makeAWorkflowWithoutExecuteOnItsConnectors(owner, connectorOwner);
		shareWorkflow(owner, key, connectorOwner);

		Map<String, Object> runOfTheConnectorOwner = RunRequests.startAndAwaitTheEnd(mvc, connectorOwner.sessionJwt(),
				key);
		Map<String, Object> runOfTheTenantAdmin = RunRequests.startAndAwaitTheEnd(mvc, anAdmin().sessionJwt(), key);

		RunAssertions.assertFailed(runOfTheConnectorOwner, RunAssertions.NO_CONNECTOR_IS_USABLE);
		RunAssertions.assertFailed(runOfTheTenantAdmin, RunAssertions.NO_CONNECTOR_IS_USABLE);
	}

	/** How a connector is unknown in the current tenant. */
	enum UnknownConnector {

		DELETED,

		/** The test moves the stored connector to another tenant, because the self-host mode has only 1 tenant. */
		IN_ANOTHER_TENANT

	}

	@ParameterizedTest
	@EnumSource
	void startNamesTheNodeOfTheUnknownConnectorWhenTheStoredOwnerHasTheRoleAdmin(UnknownConnector unknown)
			throws JSONException {
		LoggedInUser owner = anAdmin();
		LoggedInUser connectorOwner = aMember();
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, connectorOwner);
		String first = ConnectorRequests.makeFromTheConnectorDesk(mvc, connectorOwner, invoker, "Desk Tickets");
		String second = ConnectorRequests.makeFromTheConnectorDesk(mvc, connectorOwner, invoker, "Desk Objects");
		String key = make(owner, WorkflowFixture.withEachNodeType(first, second));
		switch (unknown) {
			case DELETED -> assertThat(ConnectorRequests.delete(mvc, connectorOwner.sessionJwt(), second))
				.as("the delete of the connector").hasStatus(HttpStatus.NO_CONTENT);
			case IN_ANOTHER_TENANT -> StoredConnectors.moveToAnotherTenant(mongo, second);
		}

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key);

		RunAssertions.assertFailed(run, THE_SECOND_CONNECTOR_IS_NOT_USABLE);
	}

	/** The states of an owner whose workflows do not run. */
	enum LockedOwner {

		LOCKED,

		LOCKED_WITH_THE_ROLE_ADMIN,

		/** As after a delete of the owner that stopped before its end. */
		WITH_A_DELETE_MARK,

		/** As after a make of the workflow at the same time as the delete of its owner. */
		MISSING

	}

	@ParameterizedTest
	@EnumSource
	void startFailsWithOwnerLockedWhenAnotherUserStartsTheWorkflowOfALockedOwner(LockedOwner state)
			throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String key = make(owner, WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				"""));
		shareWorkflow(owner, key, sender);
		switch (state) {
			case LOCKED -> change(owner, "{\"locked\": true}");
			case LOCKED_WITH_THE_ROLE_ADMIN -> change(owner, "{\"locked\": true, \"roles\": [\"ADMIN\"]}");
			case WITH_A_DELETE_MARK -> setADeleteMark(owner);
			case MISSING -> StoredWorkflows.setMissingOwner(mongo, key);
		}

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, sender.sessionJwt(), key);

		RunAssertions.assertFailed(run, OWNER_LOCKED);
		MvcTestResult read = RunRequests.read(mvc, sender.sessionJwt(), (String) run.get("run"));
		assertThat(read).as("the read of the sender").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read of the sender").isEqualTo(run);
	}

	@Test
	void startFailsWithOwnerLockedOnlyUntilTheAdminRemovesTheLockWhenAnotherUserStartsTheWorkflow()
			throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String key = make(owner, WorkflowFixture.withEachNodeType(ConnectorRequests.makeWithANewInvoker(mvc, owner)));
		shareWorkflow(owner, key, sender);
		change(owner, "{\"locked\": true}");

		RunAssertions.assertFailed(RunRequests.startAndAwaitTheEnd(mvc, sender.sessionJwt(), key), OWNER_LOCKED);
		change(owner, "{\"locked\": false}");

		assertTheEngineGetsTheRunOf(sender, key);
	}

	@Test
	void startGivesTheErrorOfTheOwnerAndOfTheConnectorTogetherWhenTheLockedOwnerLostExecute() throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser connectorOwner = aMember();
		String own = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String shared = ConnectorRequests.makeWithANewInvoker(mvc, connectorOwner);
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", shared);
		String key = make(owner, WorkflowFixture.withEachNodeType(own, shared));
		shareWorkflow(owner, key, connectorOwner);
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "none", shared);
		change(owner, "{\"locked\": true}");

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, connectorOwner.sessionJwt(), key);

		RunAssertions.assertFailed(run, """
				[
				  { "code": "owner-locked" },
				  { "code": "connector-not-usable", "alias": "createCI_1", "path": "/draft/nodes/createCI_1/connector" }
				]
				""");
	}

	/** The start gives a waiting run. The engine gets its job message, so the checks at the turn of the run found no error. */
	private void assertTheEngineGetsTheRunOf(LoggedInUser sender, String key) {
		MvcTestResult start = RunRequests.start(mvc, sender.sessionJwt(), key);
		RunAssertions.assertWaiting(start);
		jobMessages.awaitTheOneOf(RunRequests.runOf(start));
	}

	/**
	 * Makes a workflow of the owner with each node type while the owner has {@code execute} on the 2 connectors of the
	 * other OpenCelium user, and then removes the 2 ACL entries.
	 *
	 * @return the workflow key
	 */
	private String makeAWorkflowWithoutExecuteOnItsConnectors(LoggedInUser owner, LoggedInUser connectorOwner) {
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, connectorOwner);
		String first = ConnectorRequests.makeFromTheConnectorDesk(mvc, connectorOwner, invoker, "Desk Tickets");
		String second = ConnectorRequests.makeFromTheConnectorDesk(mvc, connectorOwner, invoker, "Desk Objects");
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", first, second);
		String key = make(owner, WorkflowFixture.withEachNodeType(first, second));
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "none", first, second);
		return key;
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	/** The owner of the workflow gives the OpenCelium user {@code execute} on it. */
	private void shareWorkflow(LoggedInUser owner, String key, LoggedInUser user) {
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), "execute")))
			.as("the share of the workflow").hasStatusOk();
	}

	/** Changes the OpenCelium user as the default admin, after its login, so that its session JWT stays as it is. */
	private void change(LoggedInUser user, String body) {
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId(), body))
			.as("the change of the OpenCelium user").hasStatusOk();
	}

	/** Puts the delete mark of a tenant admin on the stored OpenCelium user, as a stopped delete leaves it. */
	private void setADeleteMark(LoggedInUser user) {
		long marked = mongo.updateFirst(new Query(where("_id").is(user.userId())),
				new Update().set("deleteMark", anAdmin().userId()), UserDocument.class)
			.getModifiedCount();
		assertThat(marked).as("the OpenCelium users with a new delete mark").isEqualTo(1L);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** A new OpenCelium user with the role {@code ADMIN}, a tenant admin, logged in. */
	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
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
