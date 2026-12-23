package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.StoredGlobalVariables.everyoneEntry;
import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.willAnswer;

/**
 * The delete of a workflow by an OpenCelium user who is not its owner. The access level {@code delete} of an ACL entry
 * permits it, for 1 OpenCelium user and for all. The workflow is then gone for the owner too. A lower access level, also
 * {@code edit}, gives 403 and {@code access-denied}. Without an access level, the response is the one of an unknown
 * workflow key: 404 and {@code workflow-not-found}.
 * <p>
 * The write of the delete examines the access level again. When another write lowers or removes the ACL entry between the
 * first check and the write, core deletes nothing. The tests make the other write without a timing race: the repository is
 * the real one, and a spy changes the stored ACL entries directly before the write of the delete.
 * <p>
 * The tests write the ACL entries of a workflow directly into its document. The OpenCelium users have the role
 * {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class SharedWorkflowDeleteIntegrationTest {

	private static final String NOT_FOUND = "workflow-not-found";

	private static final String ACCESS_DENIED = "access-denied";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SharedWorkflowDeleteIntegrationTest.class, () -> dataDir);
	}

	@MockitoSpyBean
	WorkflowRepository repository;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@ParameterizedTest(name = "the ACL entry is for all OpenCelium users: {0}")
	@ValueSource(booleans = { false, true })
	void deleteGivesNoContentAndTheOwnerGetsWorkflowNotFoundWhenTheEntryIsDelete(boolean everyone) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String key = make(owner);
		setEntries(key, List.of(everyone ? everyoneEntry("delete") : userEntry(sender, "delete")));

		MvcTestResult delete = WorkflowRequests.delete(mvc, sender.sessionJwt(), key);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(delete).bodyText().as("the body of the delete").isEmpty();
		assertGone(owner, key);
	}

	/** The same sender deletes the workflow with the next access level, so only {@code edit} refuses the first delete. */
	@Test
	void deleteGivesAccessDeniedAndDeletesNothingWhenTheEntryIsEdit() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String key = make(owner);
		setEntries(key, List.of(userEntry(sender, "edit")));
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult withEdit = WorkflowRequests.delete(mvc, sender.sessionJwt(), key);

		LoginRequests.assertProblem(withEdit, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the workflow after the refused delete").isEqualTo(before);
		setEntries(key, List.of(userEntry(sender, "delete")));
		assertThat(WorkflowRequests.delete(mvc, sender.sessionJwt(), key)).as("the delete with the access level delete")
			.hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
	}

	/**
	 * The OpenCelium user of the ACL entry deletes the workflow after the refused delete. The key is then unknown, so the 2
	 * responses to the other OpenCelium user can be equal in each byte.
	 */
	@Test
	void deleteGivesTheResponseOfAnUnknownKeyAndDeletesNothingWhenTheOnlyEntryNamesAnotherUser() {
		LoggedInUser owner = aMember();
		LoggedInUser ofTheEntry = aMember();
		LoggedInUser other = aMember();
		String key = make(owner);
		setEntries(key, List.of(userEntry(ofTheEntry, "delete")));
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult withoutAccess = WorkflowRequests.delete(mvc, other.sessionJwt(), key);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the workflow after the refused delete").isEqualTo(before);
		assertThat(WorkflowRequests.delete(mvc, ofTheEntry.sessionJwt(), key)).as("the delete with the ACL entry")
			.hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult ofAnUnknownKey = WorkflowRequests.delete(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	@Test
	void deleteGivesAccessDeniedAndDeletesNothingWhenTheEntryIsLoweredBeforeTheWrite() {
		LoggedInUser sender = aMember();
		String key = make(aMember());
		setEntries(key, List.of(userEntry(sender, "delete")));
		List<Document> lowered = List.of(userEntry(sender, "edit"));
		Document expected = new Document(StoredWorkflows.workflow(mongo, key)).append("acl", lowered);
		AtomicBoolean otherWrite = beforeTheWrite(() -> setEntries(key, lowered));

		MvcTestResult delete = WorkflowRequests.delete(mvc, sender.sessionJwt(), key);

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(expected);
	}

	@Test
	void deleteGivesWorkflowNotFoundAndDeletesNothingWhenTheEntryIsRemovedBeforeTheWrite() {
		LoggedInUser sender = aMember();
		String key = make(aMember());
		setEntries(key, List.of(userEntry(sender, "delete")));
		Document expected = new Document(StoredWorkflows.workflow(mongo, key)).append("acl", List.of());
		AtomicBoolean otherWrite = beforeTheWrite(() -> setEntries(key, List.of()));

		MvcTestResult delete = WorkflowRequests.delete(mvc, sender.sessionJwt(), key);

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(delete, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(expected);
	}

	/**
	 * Makes the other write 1 time, directly before the next write of a delete.
	 *
	 * @return {@code true} after the other write
	 */
	private AtomicBoolean beforeTheWrite(Runnable otherWrite) {
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(invocation -> {
			if (done.compareAndSet(false, true)) {
				otherWrite.run();
			}
			return invocation.callRealMethod();
		}).given(repository).deleteWithAccessByKey(anyString(), anyString());
		return done;
	}

	/** The read of the owner gives 404, and the database keeps no document of the workflow. */
	private void assertGone(LoggedInUser owner, String key) {
		LoginRequests.assertProblem(WorkflowRequests.read(mvc, owner.sessionJwt(), key), HttpStatus.NOT_FOUND,
				NOT_FOUND);
		assertThat(StoredWorkflows.findWorkflow(mongo, key)).as("the stored workflow").isNull();
	}

	/** Makes a workflow with 1 raw request, which core must keep, and gives its key. */
	private String make(LoggedInUser owner) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNode("request_1", """
						{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
						""").toString()));
	}

	/** Replaces the stored ACL entries of the workflow. */
	private void setEntries(String key, List<Document> entries) {
		StoredWorkflows.setField(mongo, key, "acl", entries);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
