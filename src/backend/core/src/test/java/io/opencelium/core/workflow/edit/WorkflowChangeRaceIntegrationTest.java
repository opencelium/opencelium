package io.opencelium.core.workflow.edit;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.connector.nodes.UsableConnectors;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.willAnswer;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * A change of a workflow at the same time as another write. The write of the change examines the revision number, the
 * access of the sender and the workflow name again, so core keeps the full change or nothing:
 * <ul>
 * <li>Of 2 changes with the same revision number, core keeps 1, and the other one gets 412 and
 * {@code revision-mismatch}, also when its workflow name is in use.</li>
 * <li>Of 2 workflows of 1 owner that get the same name, 1 gets it, and the other change gets 409 and
 * {@code workflow-name-in-use}.</li>
 * <li>A change of a workflow that another write deletes, or gives to a new owner, gets 404 and
 * {@code workflow-not-found}. A move keeps the revision number, so only the access refuses this change.</li>
 * <li>A sender who is not the owner needs the access level {@code edit} also at the write: a lower access level gives 403
 * and {@code access-denied}, and a removed ACL entry gives 404. When the sender keeps {@code edit} and the workflow has a
 * new owner, the change gets 412 and {@code revision-mismatch}, although the revision number is the same: core examined the
 * workflow for the old owner.</li>
 * <li>Core also reads the sender from the database again: a locked sender, also the owner, and a tenant admin that loses
 * the role {@code ADMIN} get 403, and a deleted sender gets 401, also the owner when its delete starts before the write.</li>
 * </ul>
 * Some tests make the other write without a timing race: core asks the connector feature for the usable connectors
 * after it examined the access and the revision number of the request, and before the write. A spy on this question
 * makes the other write at that time.
 * <p>
 * The other change comes from another OpenCelium user with {@code edit}: core handles 1 workflow request of a user at a
 * time, so 2 changes of 1 user never run at the same time.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowChangeRaceIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final int ROUNDS = 10;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowChangeRaceIntegrationTest.class, () -> dataDir);
	}

	@MockitoSpyBean
	UsableConnectors connectors;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** The 2 changes differ in each field, so a mix of the 2 is not equal to one of them. */
	@Test
	void changeKeepsOneFullChangeWhenTwoChangesWithTheSameRevisionNumberRunAtTheSameTime() throws Exception {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();

		for (int round = 0; round < ROUNDS; round++) {
			String key = make(owner, aRequest("Sync round " + round));
			setEntries(key, List.of(userEntry(editor, "edit")));
			ObjectNode first = aRequest("Sync first " + round).put("description", "The first change.");
			ObjectNode second = WorkflowFixture.withEachBlock()
				.put("name", "Sync second " + round)
				.put("description", "The second change.");

			List<MvcTestResult> results = atTheSameTime(() -> change(owner, key, first),
					() -> change(editor, key, second));

			LoginRequests.assertProblem(theOnlyRefusedOf(results, HttpStatus.PRECONDITION_FAILED),
					HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
			assertStored(owner, key, results.getFirst().getResponse().getStatus() == HttpStatus.OK.value() ? first
					: second);
		}
	}

	/**
	 * The database keeps the names of 1 owner unique, so no check before the write can let the 2 changes through. The
	 * refused workflow stays as it was, with its name, its draft and its revision number.
	 */
	@Test
	void changeKeepsOneNameWhenTwoWorkflowsOfAnOwnerGetTheSameNameAtTheSameTime() throws Exception {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();

		for (int round = 0; round < ROUNDS; round++) {
			String keyOfTheFirst = make(owner, aRequest("Sync tickets " + round));
			String keyOfTheSecond = make(owner, aRequest("Close tickets " + round));
			setEntries(keyOfTheSecond, List.of(userEntry(editor, "edit")));
			Document firstBefore = StoredWorkflows.workflow(mongo, keyOfTheFirst);
			Document secondBefore = StoredWorkflows.workflow(mongo, keyOfTheSecond);
			ObjectNode first = WorkflowFixture.withEachBlock().put("name", "ORDERS " + round);
			ObjectNode second = WorkflowFixture.withEachBlock().put("name", "orders " + round);

			List<MvcTestResult> results = atTheSameTime(() -> change(owner, keyOfTheFirst, first),
					() -> change(editor, keyOfTheSecond, second));

			LoginRequests.assertProblem(theOnlyRefusedOf(results, HttpStatus.CONFLICT), HttpStatus.CONFLICT,
					"workflow-name-in-use");
			if (results.getFirst().getResponse().getStatus() == HttpStatus.OK.value()) {
				assertStored(owner, keyOfTheFirst, first);
				assertThat(StoredWorkflows.workflow(mongo, keyOfTheSecond)).as("the refused workflow")
					.isEqualTo(secondBefore);
			}
			else {
				assertStored(owner, keyOfTheSecond, second);
				assertThat(StoredWorkflows.workflow(mongo, keyOfTheFirst)).as("the refused workflow")
					.isEqualTo(firstBefore);
			}
		}
	}

	@ParameterizedTest(name = "the new name is in use: {0}")
	@ValueSource(booleans = { false, true })
	void changeGivesRevisionMismatchAndKeepsTheOtherChangeWhenAnotherClientChangesTheWorkflowBeforeTheWrite(
			boolean nameInUse) {
		LoggedInUser owner = aMember();
		make(owner, aRequest("Close tickets"));
		ObjectNode workflow = anOperationOf(owner);
		String key = make(owner, workflow);
		LoggedInUser editor = aMember();
		setEntries(key, List.of(userEntry(editor, "edit")));
		ObjectNode ofTheOtherClient = workflow.deepCopy().put("description", "The change of the other client.");
		AtomicBoolean otherWrite = beforeTheWrite(() -> assertThat(change(editor, key, ofTheOtherClient))
			.as("the change of the other client")
			.hasStatusOk());

		MvcTestResult change = change(owner, key,
				workflow.deepCopy().put("name", nameInUse ? "Close tickets" : "Sync orders"));

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		assertThat(otherWrite).as("the other write ran").isTrue();
		assertStored(owner, key, ofTheOtherClient);
	}

	@Test
	void changeGivesWorkflowNotFoundAndMakesNoWorkflowWhenTheWorkflowIsDeletedBeforeTheWrite() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = anOperationOf(owner);
		String key = make(owner, workflow);
		AtomicBoolean otherWrite = beforeTheWrite(() -> assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), key))
			.as("the delete")
			.hasStatus(HttpStatus.NO_CONTENT));

		MvcTestResult change = change(owner, key, workflow.put("name", "Sync orders"));

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "workflow-not-found");
		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(StoredWorkflows.findWorkflow(mongo, key)).as("the stored workflow").isNull();
	}

	/** The test changes only the owner in the document, as the move of a workflow with a free name does. */
	@Test
	void changeGivesWorkflowNotFoundAndKeepsNothingWhenTheWorkflowGetsANewOwnerBeforeTheWriteOfTheOldOwner() {
		LoggedInUser oldOwner = aMember();
		LoggedInUser newOwner = aMember();
		ObjectNode workflow = anOperationOf(oldOwner);
		String key = make(oldOwner, workflow);
		Document moved = new Document(StoredWorkflows.workflow(mongo, key)).append("owner", newOwner.userId());
		AtomicBoolean otherWrite = beforeTheWrite(
				() -> StoredWorkflows.setField(mongo, key, "owner", newOwner.userId()));

		MvcTestResult change = change(oldOwner, key, workflow.put("name", "Sync orders"));

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "workflow-not-found");
		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the workflow of the new owner").isEqualTo(moved);
	}

	/** The ACL entries of the other write are the only new value in the stored workflow. */
	@Test
	void changeGivesAccessDeniedAndKeepsNothingWhenTheEntryOfTheSenderIsLoweredBeforeTheWrite() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		ObjectNode workflow = anOperationOf(owner);
		String key = make(owner, workflow);
		setEntries(key, List.of(userEntry(editor, "edit")));
		List<Document> lowered = List.of(userEntry(editor, "view"));
		Document expected = new Document(StoredWorkflows.workflow(mongo, key)).append("acl", lowered);
		AtomicBoolean otherWrite = beforeTheWrite(() -> setEntries(key, lowered));

		MvcTestResult change = change(editor, key, workflow.put("name", "Sync orders"));

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(expected);
	}

	@Test
	void changeGivesWorkflowNotFoundAndKeepsNothingWhenTheEntryOfTheSenderIsRemovedBeforeTheWrite() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		ObjectNode workflow = anOperationOf(owner);
		String key = make(owner, workflow);
		setEntries(key, List.of(userEntry(editor, "edit")));
		Document expected = new Document(StoredWorkflows.workflow(mongo, key)).append("acl", List.of());
		AtomicBoolean otherWrite = beforeTheWrite(() -> setEntries(key, List.of()));

		MvcTestResult change = change(editor, key, workflow.put("name", "Sync orders"));

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "workflow-not-found");
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(expected);
	}

	/**
	 * The ACL entry for all OpenCelium users gives each sender {@code edit} before and after the move, and the move changes
	 * only the owner. The old owner gets no other result: core examined its change with the rules for the owner.
	 */
	@ParameterizedTest(name = "the sender is the old owner: {0}")
	@ValueSource(booleans = { true, false })
	void changeGivesRevisionMismatchAndKeepsNothingWhenTheWorkflowGetsANewOwnerBeforeTheWriteAndTheEntryIsEdit(
			boolean sentByTheOldOwner) {
		LoggedInUser oldOwner = aMember();
		LoggedInUser newOwner = aMember();
		LoggedInUser sender = sentByTheOldOwner ? oldOwner : aMember();
		ObjectNode workflow = anOperationOf(oldOwner);
		String key = make(oldOwner, workflow);
		setEntries(key, List.of(everyoneEntry("edit")));
		Document moved = new Document(StoredWorkflows.workflow(mongo, key)).append("owner", newOwner.userId());
		AtomicBoolean otherWrite = beforeTheWrite(
				() -> StoredWorkflows.setField(mongo, key, "owner", newOwner.userId()));

		MvcTestResult change = change(sender, key, workflow.put("name", "Sync orders"));

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the workflow of the new owner").isEqualTo(moved);
	}

	/** The session JWT of the sender keeps the role {@code ADMIN}, so only the stored sender refuses the write. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{\"locked\": true}", "{\"roles\": [\"MEMBER\"]}" })
	void changeGivesAccessDeniedAndKeepsNothingWhenTheTenantAdminIsLockedOrLosesItsRoleBeforeTheWrite(
			String changeOfTheAdmin) {
		LoggedInUser owner = aMember();
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		ObjectNode workflow = anOperationOf(owner);
		String key = make(owner, workflow);
		Document before = StoredWorkflows.workflow(mongo, key);
		AtomicBoolean otherWrite = beforeTheWrite(
				() -> assertThat(UserRequests.change(mvc, defaultAdmin, admin.userId(), changeOfTheAdmin))
					.as("the change of the tenant admin")
					.hasStatusOk());

		MvcTestResult change = change(admin, key, workflow.put("name", "Sync orders"));

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(before);
	}

	@ParameterizedTest(name = "the sender is the owner: {0}")
	@ValueSource(booleans = { true, false })
	void changeGivesAccessDeniedAndKeepsNothingWhenTheSenderIsLockedBeforeTheWrite(boolean sentByTheOwner) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		LoggedInUser sender = sentByTheOwner ? owner : editor;
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		ObjectNode workflow = anOperationOf(owner);
		String key = make(owner, workflow);
		setEntries(key, List.of(userEntry(editor, "edit")));
		Document before = StoredWorkflows.workflow(mongo, key);
		AtomicBoolean otherWrite = beforeTheWrite(
				() -> assertThat(UserRequests.change(mvc, defaultAdmin, sender.userId(), "{\"locked\": true}"))
					.as("the lock of the sender")
					.hasStatusOk());

		MvcTestResult change = change(sender, key, workflow.put("name", "Sync orders"));

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(before);
	}

	/** The ACL entry for all OpenCelium users stays after the delete of the sender. */
	@Test
	void changeGivesStatus401WithoutABodyAndKeepsNothingWhenTheSenderIsDeletedBeforeTheWriteAndTheEntryIsEdit() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		ObjectNode workflow = anOperationOf(owner);
		String key = make(owner, workflow);
		setEntries(key, List.of(everyoneEntry("edit")));
		Document before = StoredWorkflows.workflow(mongo, key);
		AtomicBoolean otherWrite = beforeTheWrite(
				() -> assertThat(UserRequests.delete(mvc, defaultAdmin, sender.userId())).as("the delete of the sender")
					.hasStatus(HttpStatus.NO_CONTENT));

		MvcTestResult change = change(sender, key, workflow.put("name", "Sync orders"));

		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(change).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(change).bodyText().isEmpty();
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(before);
	}

	/**
	 * Makes the other write 1 time, when core asks for the usable connectors the next time. It runs on another thread,
	 * so that the login of the change stays as it is.
	 *
	 * @return {@code true} after the other write
	 */
	private AtomicBoolean beforeTheWrite(Runnable otherWrite) {
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(invocation -> {
			if (done.compareAndSet(false, true)) {
				CompletableFuture.runAsync(otherWrite).join();
			}
			return invocation.callRealMethod();
		}).given(connectors).keysWithExecute(any(), anyCollection());
		return done;
	}

	/** Sends the 2 requests at the same time, and gives their responses in the same order. */
	private static List<MvcTestResult> atTheSameTime(Callable<MvcTestResult> first, Callable<MvcTestResult> second)
			throws Exception {
		CyclicBarrier together = new CyclicBarrier(2);
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<MvcTestResult> ofTheFirst = threads.submit(afterTheOther(together, first));
			Future<MvcTestResult> ofTheSecond = threads.submit(afterTheOther(together, second));
			return List.of(ofTheFirst.get(60, TimeUnit.SECONDS), ofTheSecond.get(60, TimeUnit.SECONDS));
		}
	}

	/** The request, which starts only when the other thread is at the barrier too. */
	private static Callable<MvcTestResult> afterTheOther(CyclicBarrier together, Callable<MvcTestResult> request) {
		return () -> {
			together.await(30, TimeUnit.SECONDS);
			return request.call();
		};
	}

	/** The refused response of 2 responses: 1 has the status code 200, and the other one the given status code. */
	private static MvcTestResult theOnlyRefusedOf(List<MvcTestResult> results, HttpStatus status) {
		assertThat(results).as("the status codes of the 2 changes")
			.extracting(result -> result.getResponse().getStatus())
			.containsExactlyInAnyOrder(HttpStatus.OK.value(), status.value());
		return results.stream()
			.filter(result -> result.getResponse().getStatus() == status.value())
			.findFirst()
			.orElseThrow();
	}

	/** The read gives the second revision number, and each field of the workflow. */
	private void assertStored(LoggedInUser reader, String key, ObjectNode workflow) {
		MvcTestResult read = WorkflowRequests.read(mvc, reader.sessionJwt(), key);
		assertThat(read).as("the read after the changes").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly(SECOND_ETAG);
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read after the changes")
			.containsAllEntriesOf(WorkflowRequests.fieldsOf(workflow.toString()));
	}

	/** A change with the revision number of a new workflow. */
	private MvcTestResult change(LoggedInUser sender, String key, ObjectNode workflow) {
		return WorkflowRequests.change(mvc, sender.sessionJwt(), key, FIRST_ETAG, workflow.toString());
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	/** The other write is the first write of a delete of the owner, before the move of its workflows. */
	@Test
	void changeGivesStatus401WithoutABodyAndKeepsNothingWhenTheOwnerGetsADeleteMarkBeforeTheWrite() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = anOperationOf(owner);
		String key = make(owner, workflow);
		Document before = StoredWorkflows.workflow(mongo, key);
		AtomicBoolean otherWrite = beforeTheWrite(
				() -> assertThat(mongo.updateFirst(new Query(where("_id").is(owner.userId())),
						new Update().set("deleteMark", "the-sender-of-the-delete"), UserDocument.class)
					.getModifiedCount()).as("the changed user documents").isEqualTo(1));

		MvcTestResult change = change(owner, key, workflow.put("name", "Sync orders"));

		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(change).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(change).bodyText().isEmpty();
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(before);
	}

	/** Replaces the stored ACL entries of the workflow. */
	private void setEntries(String key, List<Document> entries) {
		StoredWorkflows.setField(mongo, key, "acl", entries);
	}

	/** A correct workflow with the name and 1 raw request. */
	private static ObjectNode aRequest(String name) {
		return WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				""").put("name", name);
	}

	/** A correct workflow with a new connector of the owner, so core asks for the usable connectors at a change. */
	private ObjectNode anOperationOf(LoggedInUser owner) {
		return WorkflowFixture.withNode("getTickets_1", """
				{ "type": "operation", "connector": "KEY", "method": "GET", "url": "{url}/tickets" }
				""".replace("KEY", ConnectorRequests.makeWithANewInvoker(mvc, owner)));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
