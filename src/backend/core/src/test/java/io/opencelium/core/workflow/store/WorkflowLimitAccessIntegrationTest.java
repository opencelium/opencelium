package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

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
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerRequests;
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

/**
 * The access level {@code view} on a workflow is sufficient for its 2 uses at a global variable. The OpenCelium user
 * can add the workflow key to the workflow limit of a global variable, and the response for a global variable in use
 * names the workflow. An ACL entry for the OpenCelium user and one for each OpenCelium user of the tenant give the same
 * result.
 * <p>
 * Without an access level, also after the removal of the ACL entry, a workflow limit with the key gives 404 and
 * {@code workflow-not-found}, the same response as for a workflow key that no workflow has. The response for a global
 * variable in use then only counts the workflow in {@code hidden}. The OpenCelium users have the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowLimitAccessIntegrationTest {

	/** The header {@code ETag} of a new global variable. */
	private static final String FIRST_ETAG = "\"1\"";

	/** A key in the form of a workflow key that no workflow has. */
	private static final String UNKNOWN_KEY = "AAAAAAAAAAAAAAAAAAAAAA";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowLimitAccessIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** The sender adds the workflow of another owner to its own global variables. */
	@ParameterizedTest(name = "the ACL entry is for all OpenCelium users: {0}")
	@ValueSource(booleans = { false, true })
	void makeAndChangeKeepTheWorkflowInTheLimitWhenTheSenderHasViewOnIt(boolean everyone) {
		LoggedInUser ben = aMember();
		String workflow = makeWorkflow(aMember(), "Sync tickets", "No reference");
		setEntries(workflow, everyone ? everyoneEntry("view") : userEntry(ben, "view"));
		Made variable = makeVariable(ben);

		MvcTestResult make = makeLimitedTo(ben, workflow);
		MvcTestResult change = changeLimit(ben, variable, workflow);

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
		assertThat(GlobalVariableRequests.workflowsOf(make)).as("the workflow limit of the make")
			.containsExactly(workflow);
		assertThat(change).as("the change").hasStatusOk();
		assertThat(GlobalVariableRequests.workflowsOf(change)).as("the workflow limit of the change")
			.containsExactly(workflow);
		MvcTestResult read = GlobalVariableRequests.read(mvc, ben.sessionJwt(), variable.key());
		assertThat(GlobalVariableRequests.workflowsOf(read)).as("the workflow limit of the read")
			.containsExactly(workflow);
	}

	/** The only ACL entry names another OpenCelium user, whose workflow limit can have the workflow. */
	@Test
	void makeAndChangeGiveTheResponseOfAnUnknownWorkflowKeyAndKeepNothingWhenOnlyAnotherUserHasView() {
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String workflow = makeWorkflow(aMember(), "Sync tickets", "No reference");
		setEntries(workflow, userEntry(carl, "view"));
		Made variable = makeVariable(ben);
		Document before = storedVariable(variable);

		MvcTestResult make = makeLimitedTo(ben, workflow);
		MvcTestResult change = changeLimit(ben, variable, workflow);

		assertUnknownWorkflow("the make", make);
		assertUnknownWorkflow("the change", change);
		assertThat(LoginRequests.bodyOf(make)).as("the body of the make")
			.isEqualTo(LoginRequests.bodyOf(makeLimitedTo(ben, UNKNOWN_KEY)));
		assertThat(LoginRequests.bodyOf(change)).as("the body of the change")
			.isEqualTo(LoginRequests.bodyOf(changeLimit(ben, variable, UNKNOWN_KEY)));
		assertThat(storedVariable(variable)).as("the stored global variable").isEqualTo(before);
		assertThat(makeLimitedTo(carl, workflow)).as("the make of the user with view").hasStatus(HttpStatus.CREATED);
	}

	/** The owner shares the workflow through the endpoint, and then removes the ACL entry. */
	@Test
	void makeKeepsTheWorkflowInTheLimitOnlyUntilTheOwnerSetsTheEntryOfTheSenderToNone() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String workflow = makeWorkflow(owner, "Sync tickets", "No reference");

		shareWorkflow(owner, workflow, ben, "view");
		MvcTestResult withView = makeLimitedTo(ben, workflow);
		shareWorkflow(owner, workflow, ben, "none");
		MvcTestResult withoutAccess = makeLimitedTo(ben, workflow);

		assertThat(withView).as("the make with view").hasStatus(HttpStatus.CREATED);
		assertUnknownWorkflow("the make after the removal of the entry", withoutAccess);
	}

	/**
	 * 3 workflows of another owner use the global variable of the sender. The sender has {@code view} on 2 of them: 1
	 * through its own ACL entry, and 1 through the ACL entry for everyone.
	 */
	@Test
	void deleteAndChangeNameTheWorkflowsWithViewAndCountTheOtherWhenThreeWorkflowsUseTheVariable() {
		LoggedInUser ben = aMember();
		LoggedInUser owner = aMember();
		Made variable = makeVariable(ben);
		assertThat(GlobalVariableRequests.share(mvc, ben.sessionJwt(), variable.key(),
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, owner), "execute")))
			.as("the share of the global variable")
			.hasStatusOk();
		String reference = "{#global." + variable.name() + "}";
		String forBen = makeWorkflow(owner, "Sync tickets", reference);
		String forEveryone = makeWorkflow(owner, "Close tickets", reference);
		String withoutAccess = makeWorkflow(owner, "Report tickets", reference);
		setEntries(forBen, userEntry(ben, "view"));
		setEntries(forEveryone, everyoneEntry("view"));
		setEntries(withoutAccess, userEntry(aMember(), "view"));
		Document before = storedVariable(variable);

		MvcTestResult delete = GlobalVariableRequests.delete(mvc, ben.sessionJwt(), variable.key());
		MvcTestResult newName = GlobalVariableRequests.change(mvc, ben.sessionJwt(), variable.key(), FIRST_ETAG,
				"{ \"name\": \"" + GlobalVariableRequests.aName() + "\" }");

		for (MvcTestResult refused : List.of(delete, newName)) {
			GlobalVariableRequests.assertInUse(refused, Map.of(forBen, "Sync tickets", forEveryone, "Close tickets"),
					1);
			assertThat(LoginRequests.bodyOf(refused)).as("the response")
				.doesNotContain(withoutAccess, "Report tickets");
		}
		assertThat(storedVariable(variable)).as("the stored global variable").isEqualTo(before);
	}

	/** A make of a new global variable with a workflow limit of only the workflow key. */
	private MvcTestResult makeLimitedTo(LoggedInUser sender, String workflowKey) {
		return GlobalVariableRequests.make(mvc, sender.sessionJwt(),
				GlobalVariableRequests.limitedBody(GlobalVariableRequests.aName(), "5", workflowKey).toString());
	}

	/** The first change of the global variable, with a workflow limit of only the workflow key. */
	private MvcTestResult changeLimit(LoggedInUser sender, Made variable, String workflowKey) {
		return GlobalVariableRequests.change(mvc, sender.sessionJwt(), variable.key(), FIRST_ETAG,
				GlobalVariableRequests.limitChange(workflowKey));
	}

	/** The same code as the workflow endpoints give, and not the one for a missing global variable. */
	private static void assertUnknownWorkflow(String description, MvcTestResult response) {
		assertThat(response).as(description).hasStatus(HttpStatus.NOT_FOUND);
		LoginRequests.assertProblem(response, HttpStatus.NOT_FOUND, "workflow-not-found");
	}

	/** Makes a global variable with the value 5 and without a workflow limit. */
	private Made makeVariable(LoggedInUser owner) {
		String name = GlobalVariableRequests.aName();
		return new Made(name, GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "5").toString())));
	}

	private Document storedVariable(Made variable) {
		return mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.find(new Document("_id", variable.key()))
			.first();
	}

	/** Makes a workflow with 1 raw request that has the text as its body, and gives the workflow key. */
	private String makeWorkflow(LoggedInUser owner, String name, String requestBody) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withRequestBody(name, "\"" + requestBody + "\"")));
	}

	/** Replaces the stored ACL entries of the workflow. */
	private void setEntries(String workflowKey, Document... entries) {
		StoredWorkflows.setField(mongo, workflowKey, "acl", List.of(entries));
	}

	private void shareWorkflow(LoggedInUser owner, String workflowKey, LoggedInUser user, String level) {
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflowKey,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level)))
			.as("the share of the workflow with the level %s", level)
			.hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** A global variable of a make: the name in a reference, and the key in the path of an endpoint. */
	private record Made(String name, String key) {

	}

}
