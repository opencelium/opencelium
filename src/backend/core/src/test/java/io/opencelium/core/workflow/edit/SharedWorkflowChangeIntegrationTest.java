package io.opencelium.core.workflow.edit;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.assertj.core.groups.Tuple;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ArrayNode;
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
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.StoredGlobalVariables.everyoneEntry;
import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The change and the check of a workflow by an OpenCelium user who is not its owner. The access level {@code edit} of an
 * ACL entry permits {@code PUT}, {@code PATCH} and the check endpoint with the workflow key. The workflow keeps its owner
 * and its ACL entries, and the workflow names of the owner count.
 * <ul>
 * <li>Without an access level, the response is the one of an unknown workflow key: 404 and {@code workflow-not-found}. An
 * access level below {@code edit} gives 403 and {@code access-denied}. The 2 come before each other error of a change. At
 * the check endpoint, an error in the form of the body comes first, because the workflow key is in the body.</li>
 * <li>For a change of the order or of a node, the sender needs {@code execute} on the connector of each node and on each
 * global variable that a node names, also for a node without a change. If not, core refuses the change with 400 and names
 * each such node. The check endpoint gives the same errors. A change of only the layout gives warnings.</li>
 * <li>The change stays after the session JWT of the sender expires, so core reads the sender from the database. A deleted
 * sender gets 401. A locked sender and a sender with the role {@code ADMIN} only in the session JWT get 403, also with an
 * ACL entry. The check endpoint keeps nothing, so it does not read the sender. A lock and a removed role do not refuse the
 * change of the owner, but a deleted owner gets 401 too: after the move, a run would use its nodes with the access levels of
 * the new owner.</li>
 * </ul>
 * The tests write the ACL entries of a workflow directly into its document. The OpenCelium users have the role
 * {@code MEMBER}, if a test does not say that they are tenant admins.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class SharedWorkflowChangeIntegrationTest {

	/** The header {@code ETag} of a new workflow. */
	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String NOT_FOUND = "workflow-not-found";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String INVALID_WORKFLOW = "invalid-workflow";

	private static final String LOCK = "{\"locked\": true}";

	private static final String UNLOCK = "{\"locked\": false}";

	private static final String NO_ADMIN_ROLE = "{\"roles\": [\"MEMBER\"]}";

	/** The URL of the raw request after a change by another sender. */
	private static final String NEW_URL = "https://other.example.com/tickets";

	/** A raw request with only its necessary fields. */
	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SharedWorkflowChangeIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@ParameterizedTest
	@EnumSource
	void changeKeepsTheOwnerAndTheEntriesAndGivesTheNewNameWhenTheEntryOfTheSenderIsEdit(Method method) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String key = make(owner, named("Sync tickets"));
		List<Document> entries = List.of(userEntry(editor, "edit"), userEntry(aMember(), "view"));
		setEntries(key, entries);

		MvcTestResult change = method.send(mvc, editor, key, FIRST_ETAG, aNewName("Sync orders"));

		assertThat(change).as("the change").hasStatusOk();
		assertThat(etagsOf(change)).as("the header ETag").containsExactly(SECOND_ETAG);
		assertThat(WorkflowRequests.fieldsOf(change)).containsEntry("name", "Sync orders")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, owner));
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow")
			.containsEntry("name", "Sync orders")
			.containsEntry("owner", owner.userId())
			.containsEntry("acl", entries);
		assertThat(readBy(owner, key)).as("the read of the owner").containsEntry("name", "Sync orders");
	}

	/** With the access level {@code edit}, core keeps the change, so only the access level refuses each request before. */
	@ParameterizedTest
	@EnumSource
	void changeGivesAccessDeniedBeforeEachOtherErrorAndKeepsNothingWhenTheLevelIsBelowEdit(Method method) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		make(owner, named("Close tickets"));
		String key = make(owner, named("Sync tickets"));
		setEntries(key, List.of(everyoneEntry("execute")));
		Document before = StoredWorkflows.workflow(mongo, key);

		for (MvcTestResult refused : List.of(method.send(mvc, sender, key, FIRST_ETAG, aNewName("Sync orders")),
				method.send(mvc, sender, key, null, aNewName("Sync orders")),
				method.send(mvc, sender, key, "\"7\"", aNewName("Sync orders")),
				method.send(mvc, sender, key, FIRST_ETAG, new Change("no JSON", "no JSON")),
				method.send(mvc, sender, key, FIRST_ETAG, aNewName("Close tickets")))) {
			LoginRequests.assertProblem(refused, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		}

		assertUnchanged(key, before);
		setEntries(key, List.of(everyoneEntry("edit")));
		assertThat(method.send(mvc, sender, key, FIRST_ETAG, aNewName("Sync orders"))).as("the change with edit")
			.hasStatusOk();
	}

	/** The sender has a workflow with the name of the second change, and that name does not count. */
	@ParameterizedTest
	@EnumSource
	void changeGivesNameInUseOnlyForANameOfTheOwnerWhenTheEntryOfTheSenderIsEdit(Method method) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		make(owner, named("Close tickets"));
		make(editor, named("Team tickets"));
		String key = make(owner, named("Sync tickets"));
		setEntries(key, List.of(userEntry(editor, "edit")));
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult nameOfTheOwner = method.send(mvc, editor, key, FIRST_ETAG, aNewName("CLOSE tickets"));

		LoginRequests.assertProblem(nameOfTheOwner, HttpStatus.CONFLICT, "workflow-name-in-use");
		assertUnchanged(key, before);
		assertThat(method.send(mvc, editor, key, FIRST_ETAG, aNewName("Team tickets")))
			.as("the change to a name of the sender")
			.hasStatusOk();
	}

	/** The second body has the key {@code name} 2 times, so core cannot read a workflow key from it. */
	@Test
	void checkGivesAccessDeniedAfterAnErrorInTheFormOfTheBodyWhenTheLevelIsBelowEdit() {
		LoggedInUser sender = aMember();
		String key = make(aMember(), named("Sync tickets"));
		setEntries(key, List.of(userEntry(sender, "execute")));
		ObjectNode workflow = named("Sync orders").put("key", key);

		MvcTestResult withExecute = check(sender, workflow);
		MvcTestResult withAnIncorrectBody = WorkflowRequests.check(mvc, sender.sessionJwt(),
				workflow.toString().replace("\"name\":", "\"name\": \"Sync\", \"name\":"));

		LoginRequests.assertProblem(withExecute, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		LoginRequests.assertProblem(withAnIncorrectBody, HttpStatus.BAD_REQUEST, "invalid-workflow-body");
		setEntries(key, List.of(userEntry(sender, "edit")));
		MvcTestResult withEdit = check(sender, workflow);
		assertThat(withEdit).as("the check with edit").hasStatusOk();
		assertThat(findings(withEdit, "errors")).as("the errors of the check with edit").isEmpty();
	}

	/** The change gives only the raw request another URL. The 2 other nodes have the connector of the owner. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "none", "view" })
	void changeAndCheckNameEachNodeWithTheConnectorAndKeepNothingWhenTheSenderHasNoExecuteAndChangesAnotherNode(
			String level) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		share(owner, connector, editor, level);
		ObjectNode workflow = withTwoOperationsAndARequest(connector);
		String key = make(owner, workflow);
		setEntries(key, List.of(userEntry(editor, "edit")));
		Document before = StoredWorkflows.workflow(mongo, key);
		Change newUrl = aNewUrl(workflow);

		for (Method method : Method.values()) {
			MvcTestResult change = method.send(mvc, editor, key, FIRST_ETAG, newUrl);
			LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
			assertThat(findings(change, "errors")).as("the errors of %s", method)
				.containsExactlyInAnyOrder(connectorNotUsable("getTickets_1"), connectorNotUsable("createCI_1"));
			assertThat(findings(change, "warnings")).as("the warnings of %s", method).isEmpty();
		}
		MvcTestResult check = check(editor, withTheNewUrl(workflow).put("key", key));

		assertThat(check).as("the check").hasStatusOk();
		assertThat(findings(check, "errors")).as("the errors of the check")
			.containsExactlyInAnyOrder(connectorNotUsable("getTickets_1"), connectorNotUsable("createCI_1"));
		assertThat(findings(check, "warnings")).as("the warnings of the check").isEmpty();
		assertUnchanged(key, before);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "none", "view" })
	void changeAndCheckNameTheNodeWithTheGlobalVariableAndKeepNothingWhenTheSenderHasNoExecuteAndChangesAnotherNode(
			String level) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		GlobalVariable variable = aGlobalVariable(owner);
		share(owner, variable, editor, level);
		ObjectNode workflow = withAReportAndARequest(variable);
		String key = make(owner, workflow);
		setEntries(key, List.of(userEntry(editor, "edit")));
		Document before = StoredWorkflows.workflow(mongo, key);
		Change newUrl = aNewUrl(workflow);

		for (Method method : Method.values()) {
			MvcTestResult change = method.send(mvc, editor, key, FIRST_ETAG, newUrl);
			LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
			assertThat(findings(change, "errors")).as("the errors of %s", method)
				.containsExactly(globalVariableNotUsable("sendReport_1"));
			assertThat(findings(change, "warnings")).as("the warnings of %s", method).isEmpty();
		}
		MvcTestResult check = check(editor, withTheNewUrl(workflow).put("key", key));

		assertThat(check).as("the check").hasStatusOk();
		assertThat(findings(check, "errors")).as("the errors of the check")
			.containsExactly(globalVariableNotUsable("sendReport_1"));
		assertUnchanged(key, before);
	}

	/** The sender has no access level on the connector and on the global variable of the owner. */
	@ParameterizedTest
	@EnumSource
	void changeGivesAWarningAtEachNodeWhenTheSenderHasNoExecuteAndChangesOnlyTheLayout(Method method) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		ObjectNode workflow = withAnOperationAndAReport(ConnectorRequests.makeWithANewInvoker(mvc, owner),
				aGlobalVariable(owner));
		String key = make(owner, workflow);
		setEntries(key, List.of(userEntry(editor, "edit")));

		MvcTestResult change = method.send(mvc, editor, key, FIRST_ETAG, aNewLayout(workflow));

		assertThat(change).as("the change").hasStatusOk();
		assertThat(findings(change, "warnings")).as("the warnings")
			.containsExactlyInAnyOrder(connectorNotUsable("getTickets_1"), globalVariableNotUsable("sendReport_1"));
		assertThat(readBy(owner, key)).as("the read of the owner")
			.containsEntry("draft", draftOf(withTheNewLayout(workflow)))
			.containsEntry("warnings", List.of());
	}

	/**
	 * The new node has a connector of the sender that the owner cannot use. The response shows the sender nothing about the
	 * access levels of the owner, and the owner gets the warning at the read.
	 */
	@ParameterizedTest
	@EnumSource
	void changeKeepsTheNewNodeAndTheOwnerReadsItWhenTheSenderHasExecuteOnEachConnectorAndGlobalVariable(
			Method method) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		GlobalVariable variable = aGlobalVariable(owner);
		share(owner, connector, editor, "execute");
		share(owner, variable, editor, "execute");
		ObjectNode workflow = withAnOperationAndAReport(connector, variable);
		String key = make(owner, workflow);
		setEntries(key, List.of(userEntry(editor, "edit")));
		String newNode = operation(ConnectorRequests.makeWithANewInvoker(mvc, editor));
		ObjectNode changed = workflow.deepCopy();
		nodesOf(changed).set("createCI_1", WorkflowFixture.withNode("createCI_1", newNode).at("/draft/nodes/createCI_1"));
		((ArrayNode) changed.at("/draft/order")).addObject().put("alias", "createCI_1");
		String patch = """
				[ { "op": "add", "path": "/draft/nodes/createCI_1", "value": NODE },
				  { "op": "add", "path": "/draft/order/-", "value": { "alias": "createCI_1" } } ]
				""".replace("NODE", newNode);

		MvcTestResult change = method.send(mvc, editor, key, FIRST_ETAG, new Change(changed.toString(), patch));

		assertThat(change).as("the change").hasStatusOk();
		assertThat(findings(change, "warnings")).as("the warnings of the sender").isEmpty();
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read).as("the read of the owner").hasStatusOk();
		assertThat(etagsOf(read)).as("the header ETag of the read").containsExactly(SECOND_ETAG);
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read of the owner").containsEntry("draft", draftOf(changed));
		assertThat(findings(read, "warnings")).as("the warnings of the owner")
			.containsExactly(connectorNotUsable("createCI_1"));
	}

	/**
	 * The change of the OpenCelium user of the ACL entry gives the workflow the revision number 2. The test compares the
	 * responses to the other OpenCelium user with the same requests after the workflow is gone, so that they can be equal in
	 * each byte.
	 */
	@Test
	void changeAndCheckGiveTheResponseOfAnUnknownKeyAndKeepNothingWhenTheOnlyEntryNamesAnotherUser() {
		LoggedInUser editor = aMember();
		LoggedInUser other = aMember();
		String key = make(aMember(), named("Sync tickets"));
		setEntries(key, List.of(userEntry(editor, "edit")));
		assertThat(Method.PUT.send(mvc, editor, key, FIRST_ETAG, aNewName("Sync orders")))
			.as("the change by the OpenCelium user of the ACL entry")
			.hasStatusOk();
		Document before = StoredWorkflows.workflow(mongo, key);

		List<MvcTestResult> withoutAccess = requestsWithoutAccess(other, key);

		assertUnchanged(key, before);
		long removed = mongo.getCollection(StoredWorkflows.COLLECTION)
			.deleteOne(new Document("_id", key))
			.getDeletedCount();
		assertThat(removed).as("the removed workflows").isEqualTo(1L);
		List<MvcTestResult> ofAnUnknownKey = requestsWithoutAccess(other, key);
		for (MvcTestResult response : withoutAccess) {
			LoginRequests.assertProblem(response, HttpStatus.NOT_FOUND, NOT_FOUND);
			assertThat(etagsOf(response)).as("the header ETag").isEmpty();
		}
		assertThat(withoutAccess).extracting(LoginRequests::bodyOf)
			.as("the bodies")
			.isEqualTo(ofAnUnknownKey.stream().map(LoginRequests::bodyOf).toList());
	}

	/** No OpenCelium user can use a deleted connector. The rule applies to the tenant admin, and not to the owner. */
	@ParameterizedTest
	@EnumSource
	void changeGivesTheErrorOfADeletedConnectorOnlyToTheTenantAdminWhenAnotherNodeChanges(Method method) {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		ObjectNode workflow = withTwoOperationsAndARequest(connector);
		String key = make(owner, workflow);
		assertThat(ConnectorRequests.delete(mvc, owner.sessionJwt(), connector)).as("the delete of the connector")
			.hasStatus(HttpStatus.NO_CONTENT);
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult newUrlOfTheAdmin = method.send(mvc, admin, key, FIRST_ETAG, aNewUrl(workflow));

		LoginRequests.assertProblem(newUrlOfTheAdmin, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(newUrlOfTheAdmin, "errors")).as("the errors of the tenant admin")
			.containsExactlyInAnyOrder(connectorNotUsable("getTickets_1"), connectorNotUsable("createCI_1"));
		assertUnchanged(key, before);
		MvcTestResult newLayoutOfTheAdmin = method.send(mvc, admin, key, FIRST_ETAG, aNewLayout(workflow));
		assertThat(newLayoutOfTheAdmin).as("the new layout of the tenant admin").hasStatusOk();
		assertThat(findings(newLayoutOfTheAdmin, "warnings")).as("the warnings of the tenant admin")
			.containsExactlyInAnyOrder(connectorNotUsable("getTickets_1"), connectorNotUsable("createCI_1"));
		MvcTestResult newUrlOfTheOwner = method.send(mvc, owner, key, SECOND_ETAG, aNewUrl(workflow));
		assertThat(newUrlOfTheOwner).as("the new URL of the owner").hasStatusOk();
		assertThat(findings(newUrlOfTheOwner, "warnings")).as("the warnings of the owner")
			.containsExactlyInAnyOrder(connectorNotUsable("getTickets_1"), connectorNotUsable("createCI_1"));
	}

	/** The session JWT of the sender has the role {@code ADMIN} until it expires, and no ACL entry names the sender. */
	@ParameterizedTest(name = "{0} after {1}")
	@MethodSource("changesOfATenantAdmin")
	void changeGivesAccessDeniedBeforeTheRevisionNumberAndKeepsNothingWhenOnlyTheSessionJwtHasTheRoleAdmin(
			Method method, String changeOfTheAdmin) {
		LoggedInUser admin = anAdmin();
		String key = make(aMember(), named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);
		change(admin, changeOfTheAdmin);

		for (String ifMatch : new String[] { FIRST_ETAG, null, "\"7\"" }) {
			LoginRequests.assertProblem(method.send(mvc, admin, key, ifMatch, aNewName("Sync orders")),
					HttpStatus.FORBIDDEN, ACCESS_DENIED);
		}

		assertUnchanged(key, before);
	}

	/** The change of a member with the same ACL entry shows that only the stored sender refuses the tenant admin. */
	@ParameterizedTest(name = "{0} after {1}")
	@MethodSource("changesOfATenantAdmin")
	void changeGivesAccessDeniedAndKeepsNothingWhenOnlyTheSessionJwtHasTheRoleAdminAndTheEntryIsEdit(Method method,
			String changeOfTheAdmin) {
		LoggedInUser admin = anAdmin();
		String key = make(aMember(), named("Sync tickets"));
		setEntries(key, List.of(everyoneEntry("edit")));
		Document before = StoredWorkflows.workflow(mongo, key);
		change(admin, changeOfTheAdmin);

		MvcTestResult change = method.send(mvc, admin, key, FIRST_ETAG, aNewName("Sync orders"));

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertUnchanged(key, before);
		assertThat(method.send(mvc, aMember(), key, FIRST_ETAG, aNewName("Sync orders"))).as("the change of a member")
			.hasStatusOk();
	}

	/** The same request passes after the unlock, so only the lock refuses it. */
	@ParameterizedTest(name = "{0} with the access level {1}")
	@MethodSource("methodsAndLevelsFromEdit")
	void changeGivesAccessDeniedBeforeTheRevisionNumberAndKeepsNothingWhenTheSenderIsLocked(Method method,
			String level) {
		LoggedInUser editor = aMember();
		String key = make(aMember(), named("Sync tickets"));
		setEntries(key, List.of(userEntry(editor, level)));
		Document before = StoredWorkflows.workflow(mongo, key);
		change(editor, LOCK);

		for (String ifMatch : new String[] { FIRST_ETAG, null, "\"7\"" }) {
			LoginRequests.assertProblem(method.send(mvc, editor, key, ifMatch, aNewName("Sync orders")),
					HttpStatus.FORBIDDEN, ACCESS_DENIED);
		}

		assertUnchanged(key, before);
		change(editor, UNLOCK);
		assertThat(method.send(mvc, editor, key, FIRST_ETAG, aNewName("Sync orders"))).as("the change after the unlock")
			.hasStatusOk();
	}

	static Stream<Arguments> methodsAndLevelsFromEdit() {
		return Stream.of(Method.values())
			.flatMap(method -> Stream.of("edit", "delete", "admin").map(level -> arguments(method, level)));
	}

	/** The access level of the owner comes from no role, so a lock and a removed role do not refuse its change. */
	@ParameterizedTest(name = "{0} after {1}")
	@MethodSource("changesOfATenantAdmin")
	void changeGivesTheNewNameWhenTheSenderIsTheOwnerAndOnlyItsSessionJwtHasTheRoleAdmin(Method method,
			String changeOfTheOwner) {
		LoggedInUser owner = anAdmin();
		String key = make(owner, named("Sync tickets"));
		change(owner, changeOfTheOwner);

		MvcTestResult change = method.send(mvc, owner, key, FIRST_ETAG, aNewName("Sync orders"));

		assertThat(change).as("the change of the owner").hasStatusOk();
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow")
			.containsEntry("name", "Sync orders")
			.containsEntry("owner", owner.userId());
	}

	static Stream<Arguments> changesOfATenantAdmin() {
		return Stream.of(Method.values())
			.flatMap(method -> Stream.of(LOCK, NO_ADMIN_ROLE).map(change -> arguments(method, change)));
	}

	/** The ACL entry for all OpenCelium users stays after the delete of 1 of them. */
	@ParameterizedTest(name = "{0} of a sender with the role {1}")
	@MethodSource("methodsAndRoles")
	void changeGivesStatus401WithoutABodyAndKeepsNothingWhenTheSenderWasDeletedAndTheEntryIsEdit(Method method,
			String role) {
		LoggedInUser sender = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, role);
		String key = make(aMember(), named("Sync tickets"));
		setEntries(key, List.of(everyoneEntry("edit")));
		Document before = StoredWorkflows.workflow(mongo, key);
		delete(sender);

		for (String ifMatch : new String[] { FIRST_ETAG, null }) {
			MvcTestResult change = method.send(mvc, sender, key, ifMatch, aNewName("Sync orders"));
			assertUnauthorized(change);
		}

		assertUnchanged(key, before);
		assertThat(method.send(mvc, aMember(), key, FIRST_ETAG, aNewName("Sync orders"))).as("the change of a member")
			.hasStatusOk();
	}

	static Stream<Arguments> methodsAndRoles() {
		return Stream.of(Method.values())
			.flatMap(method -> Stream.of(Roles.ADMIN, Roles.MEMBER).map(role -> arguments(method, role)));
	}

	/**
	 * The mark of a delete that stopped before the move, so the workflow still belongs to the deleted OpenCelium user. After
	 * the removal of the mark, the same request of the owner passes.
	 */
	@ParameterizedTest(name = "{0} of an owner with the role {1}")
	@MethodSource("methodsAndRoles")
	void changeGivesStatus401WithoutABodyAndKeepsNothingWhenTheOwnerHasADeleteMark(Method method, String role) {
		LoggedInUser owner = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, role);
		String key = make(owner, named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);
		setDeleteMark(owner, "the-sender-of-the-delete");

		for (String ifMatch : new String[] { FIRST_ETAG, null }) {
			assertUnauthorized(method.send(mvc, owner, key, ifMatch, aNewName("Sync orders")));
		}

		assertUnchanged(key, before);
		setDeleteMark(owner, null);
		assertThat(method.send(mvc, owner, key, FIRST_ETAG, aNewName("Sync orders"))).as("the change without the mark")
			.hasStatusOk();
	}

	/** Core accepts the session JWT of the deleted tenant admin until it expires, because the check keeps nothing. */
	@Test
	void checkGivesTheResultWhenTheTenantAdminWasDeletedAfterItsLogin() {
		LoggedInUser admin = anAdmin();
		String key = make(aMember(), named("Sync tickets"));
		Document before = StoredWorkflows.workflow(mongo, key);
		delete(admin);

		MvcTestResult check = check(admin, named("Sync orders").put("key", key));

		assertThat(check).as("the check").hasStatusOk();
		assertThat(findings(check, "errors")).as("the errors").isEmpty();
		assertUnchanged(key, before);
	}

	/** The 2 changes with a revision number and without one, and the check with the workflow key. */
	private List<MvcTestResult> requestsWithoutAccess(LoggedInUser sender, String key) {
		Change newName = aNewName("Sync invoices");
		return List.of(Method.PUT.send(mvc, sender, key, SECOND_ETAG, newName),
				Method.PUT.send(mvc, sender, key, null, newName),
				Method.PATCH.send(mvc, sender, key, SECOND_ETAG, newName),
				Method.PATCH.send(mvc, sender, key, null, newName),
				check(sender, named("Sync invoices").put("key", key)));
	}

	private MvcTestResult check(LoggedInUser sender, ObjectNode workflow) {
		return WorkflowRequests.check(mvc, sender.sessionJwt(), workflow.toString());
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	/** Replaces the stored ACL entries of the workflow. */
	private void setEntries(String key, List<Document> entries) {
		StoredWorkflows.setField(mongo, key, "acl", entries);
	}

	/** The fields of the read form for the reader, who must have access. */
	private Map<String, Object> readBy(LoggedInUser reader, String key) {
		MvcTestResult read = WorkflowRequests.read(mvc, reader.sessionJwt(), key);
		assertThat(read).as("the read of the workflow").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
	}

	/** The document has each field of before, also the revision number. */
	private void assertUnchanged(String key, Document before) {
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow after the request").isEqualTo(before);
	}

	/** The answer to a request without a valid token: 401 without a body. */
	private static void assertUnauthorized(MvcTestResult response) {
		assertThat(response).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(response).bodyText().isEmpty();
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

	private static Tuple connectorNotUsable(String alias) {
		return tuple(alias, "/draft/nodes/" + alias + "/connector", "connector-not-usable");
	}

	/** The finding of a node whose request has the reference to the global variable as its body. */
	private static Tuple globalVariableNotUsable(String alias) {
		return tuple(alias, "/draft/nodes/" + alias + "/request/body", "global-variable-not-usable");
	}

	private static Object draftOf(ObjectNode workflow) {
		return WorkflowRequests.fieldsOf(workflow.toString()).get("draft");
	}

	/** A correct workflow with the name and 1 raw request. */
	private static ObjectNode named(String name) {
		return WorkflowFixture.withNode("request_1", REQUEST).put("name", name);
	}

	/** A correct workflow: 2 connector operations with the connector, and then the raw request {@code request_1}. */
	private static ObjectNode withTwoOperationsAndARequest(String connector) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation(connector));
		nodes.put("createCI_1", operation(connector));
		nodes.put("request_1", REQUEST);
		return WorkflowFixture.withNodes(nodes);
	}

	/** A correct workflow: a raw request that names the global variable, and then the raw request {@code request_1}. */
	private static ObjectNode withAReportAndARequest(GlobalVariable variable) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("sendReport_1", report(variable));
		nodes.put("request_1", REQUEST);
		return WorkflowFixture.withNodes(nodes);
	}

	/** A correct workflow: a connector operation, and then a raw request that names the global variable. */
	private static ObjectNode withAnOperationAndAReport(String connector, GlobalVariable variable) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation(connector));
		nodes.put("sendReport_1", report(variable));
		return WorkflowFixture.withNodes(nodes);
	}

	/** A connector operation without a rule to break other than the rule of its connector. */
	private static String operation(String connector) {
		return """
				{ "type": "operation", "connector": "KEY", "operation": "getTicket", "method": "GET",
				  "url": "{url}/tickets", "request": { "header": { "Authorization": "{authorization}" } } }
				""".replace("KEY", connector);
	}

	private static String report(GlobalVariable variable) {
		return """
				{ "type": "request", "method": "POST", "url": "https://mail.example.com/reports",
				  "request": { "body": "{#global.NAME}" } }
				""".replace("NAME", variable.name());
	}

	private static ObjectNode nodesOf(ObjectNode workflow) {
		return (ObjectNode) workflow.at("/draft/nodes");
	}

	/** A change of only the workflow name, for a workflow of {@link #named}. */
	private static Change aNewName(String name) {
		return new Change(named(name).toString(),
				"[ { \"op\": \"replace\", \"path\": \"/name\", \"value\": \"" + name + "\" } ]");
	}

	/** A change of only the URL of the node {@code request_1} of the workflow. */
	private static Change aNewUrl(ObjectNode workflow) {
		return new Change(withTheNewUrl(workflow).toString(),
				"[ { \"op\": \"replace\", \"path\": \"/draft/nodes/request_1/url\", \"value\": \"" + NEW_URL + "\" } ]");
	}

	private static ObjectNode withTheNewUrl(ObjectNode workflow) {
		ObjectNode changed = workflow.deepCopy();
		((ObjectNode) nodesOf(changed).get("request_1")).put("url", NEW_URL);
		return changed;
	}

	/** A change of only the layout of the workflow, which has no layout before. */
	private static Change aNewLayout(ObjectNode workflow) {
		return new Change(withTheNewLayout(workflow).toString(),
				"[ { \"op\": \"add\", \"path\": \"/draft/layout\", \"value\": { \"getTickets_1\": { \"x\": 80 } } } ]");
	}

	private static ObjectNode withTheNewLayout(ObjectNode workflow) {
		ObjectNode changed = workflow.deepCopy();
		((ObjectNode) changed.get("draft")).putObject("layout").putObject("getTickets_1").put("x", 80);
		return changed;
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** A new OpenCelium user with the role {@code ADMIN}, a tenant admin, logged in. */
	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	/** Deletes the OpenCelium user as the default admin, after its login, so that its session JWT is still valid. */
	private void delete(LoggedInUser user) {
		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId()))
			.as("the delete of the OpenCelium user")
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	/**
	 * Sets the delete mark of the stored OpenCelium user, as the first write of a delete does.
	 *
	 * @param mark the user ID of the sender of the delete; {@code null} removes the mark
	 */
	private void setDeleteMark(LoggedInUser user, String mark) {
		Update change = mark == null ? new Update().unset("deleteMark") : new Update().set("deleteMark", mark);
		assertThat(mongo.updateFirst(new Query(where("_id").is(user.userId())), change, UserDocument.class)
			.getModifiedCount()).as("the changed user documents").isEqualTo(1);
	}

	/** Changes the OpenCelium user as the default admin, after its login, so that its session JWT stays as it is. */
	private void change(LoggedInUser user, String body) {
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId(), body))
			.as("the change of the OpenCelium user")
			.hasStatusOk();
	}

	private GlobalVariable aGlobalVariable(LoggedInUser owner) {
		String name = GlobalVariableRequests.aName();
		return new GlobalVariable(name, GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc,
				owner.sessionJwt(), GlobalVariableRequests.body(name, "5").toString())));
	}

	/** @param level the access level of the user on the connector; {@code none} for no ACL entry */
	private void share(LoggedInUser owner, String connector, LoggedInUser user, String level) {
		assertThat(ConnectorRequests.share(mvc, owner.sessionJwt(), connector,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level)))
			.as("the share of the connector with the access level %s", level)
			.hasStatusOk();
	}

	/** @param level the access level of the user on the global variable; {@code none} for no ACL entry */
	private void share(LoggedInUser owner, GlobalVariable variable, LoggedInUser user, String level) {
		assertThat(GlobalVariableRequests.share(mvc, owner.sessionJwt(), variable.key(),
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level)))
			.as("the share of the global variable with the access level %s", level)
			.hasStatusOk();
	}

	/** The 2 endpoints of a change of a workflow. */
	enum Method {

		PUT {

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, Change change) {
				return WorkflowRequests.change(mvc, sender.sessionJwt(), key, ifMatch, change.workflow());
			}

		},

		PATCH {

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, Change change) {
				return WorkflowRequests.patch(mvc, sender.sessionJwt(), key, ifMatch, change.patch());
			}

		};

		/** @param ifMatch the value of the header {@code If-Match}; {@code null} for a request without the header */
		abstract MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, Change change);

	}

	/**
	 * 1 change in the form of each endpoint.
	 *
	 * @param workflow the JSON text of the full workflow after the change
	 * @param patch    the JSON Patch that gives the same workflow
	 */
	private record Change(String workflow, String patch) {

	}

	/** A global variable of a make: the name in a reference, and the key in the path of an endpoint. */
	private record GlobalVariable(String name, String key) {

	}

}
