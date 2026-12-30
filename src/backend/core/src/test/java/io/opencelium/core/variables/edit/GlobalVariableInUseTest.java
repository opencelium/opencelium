package io.opencelium.core.variables.edit;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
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
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A global variable is in use when a node of a workflow or a value of a connector of the tenant has a reference to it.
 * The workflows and the connectors of each owner count. Core then refuses these requests with the status code 409 and
 * the code {@code global-variable-in-use}, and it keeps nothing of them:
 * <ul>
 * <li>the delete</li>
 * <li>a change of the name, also when only its capital letters change, and a change of {@code secret}</li>
 * <li>a new workflow limit without a workflow that uses the global variable, and each new workflow limit while a
 * connector uses it.</li>
 * </ul>
 * The response gives the key and the name of each such workflow and connector that the sender can read, and only the
 * number of the others in {@code hidden}. No workflow of the tests has an ACL entry, so only the owner and the tenant
 * admin can read it.
 * <p>
 * Core examines the access to the global variable and {@code If-Match} before the use, but a delete does not use
 * {@code If-Match}. Core accepts a change that keeps the name, {@code secret} and the workflow limit, also while the
 * stored workflow limit leaves out a workflow that uses the global variable: only a new workflow limit can break a
 * reference. After the last workflow and the last connector that use the global variable are gone, core accepts the
 * delete.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class GlobalVariableInUseTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String THIRD_ETAG = "\"3\"";

	private static final String ADDRESS = "https://chat.example.com";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableInUseTest.class, () -> dataDir);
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
	SecretProvider secrets;

	private StoredGlobalVariables storage;

	@BeforeEach
	void readTheDatabaseOfTheTest() {
		storage = new StoredGlobalVariables(mongo, tenantRunner, secrets);
	}

	@Test
	void deleteGivesInUseWithTheKeyAndTheNameOfTheWorkflowAndDeletesNothingWhenAWorkflowOfTheOwnerUsesTheVariable() {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner);
		String workflow = makeWorkflow(owner, "Sync tickets", variable);
		Document before = storage.variable(variable.key());

		MvcTestResult delete = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable.key());

		GlobalVariableRequests.assertInUse(delete, Map.of(workflow, "Sync tickets"), 0);
		assertThat(storage.variable(variable.key())).as("the stored global variable").isEqualTo(before);
		assertThat(GlobalVariableRequests.read(mvc, owner.sessionJwt(), variable.key())).as("the read").hasStatusOk();
	}

	@Test
	void deleteGivesNoContentOnlyAfterTheLastWorkflowThatUsesTheVariableIsDeleted() {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner);
		String first = makeWorkflow(owner, "Sync tickets", variable);
		String second = makeWorkflow(owner, "Close tickets", variable);

		MvcTestResult withBoth = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable.key());
		deleteWorkflow(owner, first);
		MvcTestResult withTheSecond = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable.key());
		deleteWorkflow(owner, second);
		MvcTestResult withNone = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable.key());

		GlobalVariableRequests.assertInUse(withBoth, Map.of(first, "Sync tickets", second, "Close tickets"), 0);
		GlobalVariableRequests.assertInUse(withTheSecond, Map.of(second, "Close tickets"), 0);
		assertThat(withNone).as("the delete without a workflow").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storage.findVariable(variable.key())).as("the stored global variable").isNull();
	}

	@Test
	void deleteAndChangeGiveAnEmptyListOfConnectorsWhenOnlyAWorkflowUsesTheVariable() {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner);
		String workflow = makeWorkflow(owner, "Sync tickets", variable);

		MvcTestResult delete = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable.key());
		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), FIRST_ETAG,
				"{ \"name\": \"" + GlobalVariableRequests.aName() + "\" }");

		GlobalVariableRequests.assertInUse(delete, Map.of(workflow, "Sync tickets"), Map.of(), 0);
		GlobalVariableRequests.assertInUse(change, Map.of(workflow, "Sync tickets"), Map.of(), 0);
	}

	@Test
	void deleteGivesNoContentOnlyAfterTheWorkflowAndTheConnectorThatUseTheVariableAreDeleted() {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner);
		String workflow = makeWorkflow(owner, "Sync tickets", variable);
		String connector = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner,
				ConnectorRequests.uploadTheConnectorDesk(mvc, owner), "Desk Prod",
				Map.of("team", "{#global." + variable.name() + "}"));

		MvcTestResult withBoth = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable.key());
		deleteWorkflow(owner, workflow);
		MvcTestResult withTheConnector = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable.key());
		assertThat(ConnectorRequests.delete(mvc, owner.sessionJwt(), connector)).as("the delete of the connector")
			.hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult withNone = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable.key());

		GlobalVariableRequests.assertInUse(withBoth, Map.of(workflow, "Sync tickets"), Map.of(connector, "Desk Prod"),
				0);
		GlobalVariableRequests.assertInUse(withTheConnector, Map.of(), Map.of(connector, "Desk Prod"), 0);
		assertThat(withNone).as("the delete without a use").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storage.findVariable(variable.key())).as("the stored global variable").isNull();
	}

	/** Each body also has a new value, which core does not keep. The secret storage gets no value of the last body. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("changesThatBreakAReference")
	void changeGivesInUseAndKeepsNothingWhenItBreaksAReferenceOfAWorkflow(String form, UnaryOperator<String> bodyFor) {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner);
		String workflow = makeWorkflow(owner, "Sync tickets", variable);
		Document before = storage.variable(variable.key());
		Set<String> secretsBefore = storage.secretIds();
		String marker = marker();

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), FIRST_ETAG,
				bodyFor.apply(variable.name()).replace("MARKER", marker));

		GlobalVariableRequests.assertInUse(change, Map.of(workflow, "Sync tickets"), 0);
		assertThat(LoginRequests.bodyOf(change)).as("the error response").doesNotContain(marker);
		assertThat(storage.variable(variable.key())).as("the stored global variable").isEqualTo(before);
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	static Stream<Arguments> changesThatBreakAReference() {
		return Stream.of(
				arguments("a new name", bodyFor(
						_ -> "{ \"name\": \"" + GlobalVariableRequests.aName() + "\", \"value\": \"MARKER\" }")),
				arguments("other capital letters in the name", bodyFor(
						name -> "{ \"name\": \"" + name.toUpperCase(Locale.ROOT) + "\", \"value\": \"MARKER\" }")),
				arguments("secret", bodyFor(_ -> "{ \"secret\": true, \"value\": \"MARKER\", \"addresses\": [ \""
						+ ADDRESS + "\" ] }")));
	}

	/** The compiler needs the type of a lambda expression in {@link Arguments}. */
	private static UnaryOperator<String> bodyFor(UnaryOperator<String> bodyForTheName) {
		return bodyForTheName;
	}

	/**
	 * A save accepts no reference to a secret in a body. So the workflow gets the reference while the name is the name of a
	 * global variable that is not secret, and a secret one then has the name.
	 */
	@Test
	void changeAndDeleteGiveInUseAndKeepTheSecretWhenAWorkflowUsesASecretVariable() {
		LoggedInUser owner = aMember();
		Made removed = makeVariable(owner);
		String workflow = makeWorkflow(owner, "Sync tickets", removed);
		StoredGlobalVariables.remove(mongo, removed.key());
		String value = marker();
		String key = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.secretBody(removed.name(), value, ADDRESS).toString()));
		Document before = storage.variable(key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"secret\": false, \"value\": \"Sales\" }");
		MvcTestResult delete = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), key);

		GlobalVariableRequests.assertInUse(change, Map.of(workflow, "Sync tickets"), 0);
		GlobalVariableRequests.assertInUse(delete, Map.of(workflow, "Sync tickets"), 0);
		assertThat(storage.variable(key)).as("the stored global variable").isEqualTo(before);
		assertThat(storage.plaintextOf(storage.secretIdOf(key))).as("the value in the secret storage")
			.isEqualTo(value);
	}

	/** The response names only the workflow that the new workflow limit leaves out, and not the one that it has. */
	@Test
	void changeGivesInUseOnlyWhileTheNewLimitLeavesOutAWorkflowThatUsesTheVariable() {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner);
		String inside = makeWorkflow(owner, "Sync tickets", variable);
		String outside = makeWorkflow(owner, "Close tickets", variable);
		Document before = storage.variable(variable.key());

		MvcTestResult withOne = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), FIRST_ETAG,
				GlobalVariableRequests.limitChange(inside));
		Document afterTheRefusal = storage.variable(variable.key());
		MvcTestResult withBoth = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), FIRST_ETAG,
				GlobalVariableRequests.limitChange(inside, outside));

		GlobalVariableRequests.assertInUse(withOne, Map.of(outside, "Close tickets"), 0);
		assertThat(afterTheRefusal).as("the stored global variable after the refused change").isEqualTo(before);
		assertThat(withBoth).as("the change with both workflows").hasStatusOk();
		assertThat(GlobalVariableRequests.workflowsOf(withBoth)).as("the workflow limit")
			.containsExactlyInAnyOrder(inside, outside);
	}

	/** The 2 workflows are in the stored workflow limit, and only the first one uses the global variable. */
	@Test
	void changeGivesInUseAndKeepsTheLimitWhenItRemovesAWorkflowThatUsesTheVariableFromTheLimit() {
		LoggedInUser owner = aMember();
		String using = makeWorkflowWithoutAReference(owner, "Sync tickets");
		String other = makeWorkflowWithoutAReference(owner, "Close tickets");
		Made variable = makeLimited(owner, GlobalVariableRequests.aName(), using, other);
		assertThat(WorkflowRequests.change(mvc, owner.sessionJwt(), using, FIRST_ETAG,
				workflowNaming("Sync tickets", variable)))
			.as("the change of the workflow of the limit").hasStatusOk();
		Document before = storage.variable(variable.key());

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), FIRST_ETAG,
				GlobalVariableRequests.limitChange(other));

		GlobalVariableRequests.assertInUse(change, Map.of(using, "Sync tickets"), 0);
		assertThat(storage.variable(variable.key())).as("the stored global variable").isEqualTo(before);
	}

	/**
	 * No request gives this state. So the workflow gets the reference while a global variable without a workflow limit has
	 * the name, and a limited one then has the name. The change that repeats the stored workflow limit gives no new one.
	 */
	@Test
	void changeGivesInUseOnlyForANewNameWhenTheStoredLimitLeavesOutAWorkflowThatUsesTheVariable() {
		LoggedInUser owner = aMember();
		String inside = makeWorkflowWithoutAReference(owner, "Close tickets");
		Made removed = makeVariable(owner);
		String outside = makeWorkflow(owner, "Sync tickets", removed);
		StoredGlobalVariables.remove(mongo, removed.key());
		Made variable = makeLimited(owner, removed.name(), inside);

		MvcTestResult newValue = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), FIRST_ETAG,
				"{ \"value\": 7 }");
		MvcTestResult sameLimit = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), SECOND_ETAG,
				"{ \"value\": 8, \"workflows\": [ \"" + inside + "\" ] }");
		Document before = storage.variable(variable.key());
		MvcTestResult newName = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), THIRD_ETAG,
				"{ \"name\": \"" + GlobalVariableRequests.aName() + "\" }");

		assertThat(newValue).as("the change of only the value").hasStatusOk();
		assertThat(GlobalVariableRequests.valueOf(newValue)).as("the value after the first change")
			.isEqualTo(GlobalVariableRequests.json("7"));
		assertThat(sameLimit).as("the change with the same limit").hasStatusOk();
		assertThat(GlobalVariableRequests.valueOf(sameLimit)).as("the value after the second change")
			.isEqualTo(GlobalVariableRequests.json("8"));
		assertThat(GlobalVariableRequests.workflowsOf(sameLimit)).as("the workflow limit").containsExactly(inside);
		GlobalVariableRequests.assertInUse(newName, Map.of(outside, "Sync tickets"), 0);
		assertThat(storage.variable(variable.key())).as("the stored global variable").isEqualTo(before);
	}

	/**
	 * The owner of the global variable and 2 other OpenCelium users have a workflow with the reference. An OpenCelium user
	 * with the access level delete can send the delete too, and it reads only its own workflow. The tenant admin reads
	 * each workflow.
	 */
	@Test
	void deleteNamesOnlyTheWorkflowsThatTheSenderCanReadAndCountsTheOthersWhenWorkflowsOfThreeOwnersUseTheVariable() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		Made variable = makeVariable(owner);
		share(owner, variable, ben, "delete");
		share(owner, variable, carl, "execute");
		String ofTheOwner = makeWorkflow(owner, "Sync tickets", variable);
		String ofBen = makeWorkflow(ben, "Close tickets", variable);
		String ofCarl = makeWorkflow(carl, "Report tickets", variable);

		MvcTestResult byTheOwner = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable.key());
		MvcTestResult byBen = GlobalVariableRequests.delete(mvc, ben.sessionJwt(), variable.key());
		MvcTestResult byTheAdmin = GlobalVariableRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				variable.key());

		GlobalVariableRequests.assertInUse(byTheOwner, Map.of(ofTheOwner, "Sync tickets"), 2);
		assertThat(LoginRequests.bodyOf(byTheOwner)).as("the response to the owner")
			.doesNotContain(ofBen, ofCarl, "Close tickets", "Report tickets", ben.userId(), carl.userId(),
					LoginRequests.usernameOf(mongo, ben), LoginRequests.usernameOf(mongo, carl));
		GlobalVariableRequests.assertInUse(byBen, Map.of(ofBen, "Close tickets"), 2);
		GlobalVariableRequests.assertInUse(byTheAdmin,
				Map.of(ofTheOwner, "Sync tickets", ofBen, "Close tickets", ofCarl, "Report tickets"), 0);
	}

	/** The new name and the new workflow limit break the same reference of a workflow that the owner cannot read. */
	@Test
	void changeOnlyCountsTheWorkflowWhenTheOwnerCannotReadIt() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		Made variable = makeVariable(owner);
		share(owner, variable, other, "execute");
		String ofTheOther = makeWorkflow(other, "Close tickets", variable);
		String ofTheOwner = makeWorkflow(owner, "Sync tickets", variable);

		MvcTestResult newName = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), FIRST_ETAG,
				"{ \"name\": \"" + GlobalVariableRequests.aName() + "\" }");
		MvcTestResult newLimit = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), FIRST_ETAG,
				GlobalVariableRequests.limitChange(ofTheOwner));

		GlobalVariableRequests.assertInUse(newName, Map.of(ofTheOwner, "Sync tickets"), 1);
		GlobalVariableRequests.assertInUse(newLimit, Map.of(), 1);
		assertThat(LoginRequests.bodyOf(newLimit)).as("the response to the new workflow limit")
			.doesNotContain(ofTheOther, "Close tickets");
	}

	@Test
	void changeExaminesIfMatchBeforeTheUseWhenAWorkflowUsesTheVariable() {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner);
		String workflow = makeWorkflow(owner, "Sync tickets", variable);
		String newName = "{ \"name\": \"" + GlobalVariableRequests.aName() + "\" }";

		MvcTestResult without = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), null, newName);
		MvcTestResult withAnother = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), "\"7\"",
				newName);
		MvcTestResult withTheStored = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), FIRST_ETAG,
				newName);

		LoginRequests.assertProblem(without, HttpStatus.PRECONDITION_REQUIRED, "revision-required");
		LoginRequests.assertProblem(withAnother, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		GlobalVariableRequests.assertInUse(withTheStored, Map.of(workflow, "Sync tickets"), 0);
	}

	/** A sender that cannot delete the global variable must not learn from the response that workflows use it. */
	@Test
	void deleteGivesNoUseToASenderBelowTheAccessLevelDeleteWhenAWorkflowUsesTheVariable() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		LoggedInUser stranger = aMember();
		Made variable = makeVariable(owner);
		share(owner, variable, editor, "edit");
		String workflow = makeWorkflow(owner, "Sync tickets", variable);

		MvcTestResult byTheEditor = GlobalVariableRequests.delete(mvc, editor.sessionJwt(), variable.key());
		MvcTestResult byTheStranger = GlobalVariableRequests.delete(mvc, stranger.sessionJwt(), variable.key());
		MvcTestResult byTheOwner = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable.key());

		LoginRequests.assertProblem(byTheEditor, HttpStatus.FORBIDDEN, "access-denied");
		LoginRequests.assertProblem(byTheStranger, HttpStatus.NOT_FOUND, "global-variable-not-found");
		for (MvcTestResult refused : new MvcTestResult[] { byTheEditor, byTheStranger }) {
			assertThat(refused).bodyJson().doesNotHavePath("$.workflows").doesNotHavePath("$.hidden");
		}
		GlobalVariableRequests.assertInUse(byTheOwner, Map.of(workflow, "Sync tickets"), 0);
	}

	/** The session JWT of the deleted tenant admin has the role {@code ADMIN} until it expires. */
	@Test
	void deleteAndChangeGiveStatus401WithoutTheWorkflowWhenTheTenantAdminWasDeletedAfterItsLogin() {
		LoggedInUser owner = aMember();
		LoggedInUser deletedAdmin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		Made variable = makeVariable(owner);
		makeWorkflow(owner, "Sync tickets", variable);
		Document before = storage.variable(variable.key());
		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), deletedAdmin.userId()))
			.as("the delete of the tenant admin").hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult delete = GlobalVariableRequests.delete(mvc, deletedAdmin.sessionJwt(), variable.key());
		MvcTestResult change = GlobalVariableRequests.change(mvc, deletedAdmin.sessionJwt(), variable.key(), FIRST_ETAG,
				"{ \"name\": \"" + GlobalVariableRequests.aName() + "\" }");

		assertThat(delete).as("the delete").hasStatus(HttpStatus.UNAUTHORIZED).bodyText().isEmpty();
		assertThat(change).as("the change").hasStatus(HttpStatus.UNAUTHORIZED).bodyText().isEmpty();
		assertThat(storage.variable(variable.key())).as("the stored global variable").isEqualTo(before);
	}

	/** The body gives the name, {@code secret} and the workflow limit as they are, so only the other 2 fields change. */
	@Test
	void changeGivesOkWhenAWorkflowUsesTheVariableAndTheChangeBreaksNoReference() {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner);
		makeWorkflow(owner, "Sync tickets", variable);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), FIRST_ETAG,
				"{ \"name\": \"" + variable.name() + "\", \"secret\": false, \"workflows\": null, \"value\": 7,"
						+ " \"description\": \"The largest number of tickets.\" }");

		assertThat(change).as("the change").hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag")
			.containsExactly(SECOND_ETAG);
		MvcTestResult read = GlobalVariableRequests.read(mvc, owner.sessionJwt(), variable.key());
		assertThat(GlobalVariableRequests.valueOf(read)).as("the value").isEqualTo(GlobalVariableRequests.json("7"));
		assertThat(read).bodyJson().extractingPath("$.description").isEqualTo("The largest number of tickets.");
	}

	/** Makes a global variable with the value 5 and without a workflow limit. */
	private Made makeVariable(LoggedInUser owner) {
		String name = GlobalVariableRequests.aName();
		return new Made(name, GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "5").toString())));
	}

	/** Makes a global variable with the value 5 and with a workflow limit of the workflows. */
	private Made makeLimited(LoggedInUser owner, String name, String... workflowKeys) {
		return new Made(name, GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.limitedBody(name, "5", workflowKeys).toString())));
	}

	/** Makes a workflow with a reference to the global variable, and gives its workflow key. */
	private String makeWorkflow(LoggedInUser owner, String name, Made variable) {
		return WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflowNaming(name, variable)));
	}

	private String makeWorkflowWithoutAReference(LoggedInUser owner, String name) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withRequestBody(name, "\"No reference\"")));
	}

	/** A workflow with 1 node, a raw request whose body is a reference to the global variable. */
	private static String workflowNaming(String workflowName, Made variable) {
		return WorkflowFixture.withRequestBody(workflowName, "\"{#global." + variable.name() + "}\"");
	}

	private void deleteWorkflow(LoggedInUser owner, String key) {
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), key)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	private void share(LoggedInUser owner, Made variable, LoggedInUser user, String level) {
		assertThat(GlobalVariableRequests.share(mvc, owner.sessionJwt(), variable.key(),
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level)))
			.as("the share with the access level %s", level).hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** A text that occurs in no other place; letters and digits only. */
	private static String marker() {
		return "Marker" + UUID.randomUUID().toString().replace("-", "");
	}

	/** A global variable of a make: the name in a reference, and the key in the path of an endpoint. */
	private record Made(String name, String key) {

	}

}
