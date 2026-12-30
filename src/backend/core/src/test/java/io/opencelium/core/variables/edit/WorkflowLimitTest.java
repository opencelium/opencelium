package io.opencelium.core.variables.edit;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.assertj.core.groups.Tuple;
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
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.secret.SecretProvider;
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
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The field {@code workflows} of a global variable is its workflow limit: 1 to 100 workflow keys. A make and a change
 * can give it, and the read and the list show it. {@code null} is the default: each workflow can use the global variable.
 * <p>
 * A list that breaks the rule gets the status code 400, and {@code errors} names the field. The sender must have access
 * to each new workflow key. An unknown workflow key and a workflow without access get the same response with 404. A key
 * that the workflow limit has already is not new. Core examines the workflow keys after the revision number and the
 * fields, and before the use of the global variable.
 * <p>
 * Only a workflow of the workflow limit can get a reference to the global variable: each other save gets the status code
 * 400 with the error {@code global-variable-outside-limit} at the text. A make has no workflow key, so each workflow
 * limit refuses it. The workflow limit gives no access level, so a sender without {@code execute} gets only the error of
 * an unknown name. A node without a change gets a warning. The key of a deleted workflow stays in the workflow limit, so
 * then no workflow can use the global variable.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowLimitTest {

	private static final String OUTSIDE_LIMIT = "global-variable-outside-limit";

	private static final String NOT_USABLE = "global-variable-not-usable";

	private static final String INVALID_FIELDS = "invalid-global-variable";

	private static final String INVALID_WORKFLOW = "invalid-workflow";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String THIRD_ETAG = "\"3\"";

	private static final String ADDRESS = "https://chat.example.com";

	/** A text in the form of a workflow key that no workflow has. */
	private static final String UNKNOWN_KEY = "AAAAAAAAAAAAAAAAAAAAAA";

	/** The largest number of workflow keys in a workflow limit. */
	private static final int LARGEST_LIMIT = 100;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowLimitTest.class, () -> dataDir);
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
	void makeAndReadAndListShowTheLimitWhenTheBodyOfTheMakeGivesOne() {
		LoggedInUser owner = aMember();
		String first = makeWorkflow(owner, "Sync tickets");
		String second = makeWorkflow(owner, "Close tickets");

		MvcTestResult make = GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.limitedBody(GlobalVariableRequests.aName(), "5", first, second).toString());

		String key = GlobalVariableRequests.keyOf(make);
		assertThat(GlobalVariableRequests.workflowsOf(make)).as("the workflow limit of the make")
			.containsExactlyInAnyOrder(first, second);
		assertThat(limitOf(owner, key)).as("the workflow limit of the read").containsExactlyInAnyOrder(first, second);
		MvcTestResult list = GlobalVariableRequests.list(mvc, owner.sessionJwt());
		assertThat(list).as("the list").hasStatusOk();
		assertThat(JsonPath.<List<List<String>>>read(LoginRequests.bodyOf(list), "$[*].workflows"))
			.as("the workflow limits of the list").singleElement().satisfies(
					limit -> assertThat(limit).containsExactlyInAnyOrder(first, second));
	}

	@Test
	void makeGivesNoLimitWhenTheBodyGivesNullForTheLimit() {
		LoggedInUser owner = aMember();
		ObjectNode body = GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5");
		body.putNull("workflows");

		MvcTestResult make = GlobalVariableRequests.make(mvc, owner.sessionJwt(), body.toString());

		String key = GlobalVariableRequests.keyOf(make);
		assertThat(GlobalVariableRequests.workflowsOf(make)).as("the workflow limit of the make").isNull();
		assertThat(limitOf(owner, key)).as("the workflow limit of the read").isNull();
	}

	/** The second change does not name the workflow limit, and {@code null} gives its default. */
	@Test
	void changeSetsTheLimitKeepsItWithoutTheFieldAndRemovesItWithNull() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, "Sync tickets");
		Made variable = makeVariable(owner, GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5"));

		MvcTestResult set = change(owner, variable, FIRST_ETAG, GlobalVariableRequests.limitChange(workflow));
		List<String> afterTheFirst = limitOf(owner, variable.key());
		MvcTestResult ofTheValue = change(owner, variable, SECOND_ETAG, "{ \"value\": 7 }");
		List<String> afterTheSecond = limitOf(owner, variable.key());
		MvcTestResult removed = change(owner, variable, THIRD_ETAG, "{ \"workflows\": null }");

		assertThat(set).as("the change that sets the limit").hasStatusOk();
		assertThat(set.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly(SECOND_ETAG);
		assertThat(GlobalVariableRequests.workflowsOf(set)).as("the limit in the response").containsExactly(workflow);
		assertThat(afterTheFirst).as("the limit after the first change").containsExactly(workflow);
		assertThat(GlobalVariableRequests.workflowsOf(ofTheValue)).as("the limit in the response of the second change")
			.containsExactly(workflow);
		assertThat(afterTheSecond).as("the limit after the second change").containsExactly(workflow);
		assertThat(removed).as("the change that removes the limit").hasStatusOk();
		assertThat(GlobalVariableRequests.workflowsOf(removed)).as("the limit in the last response").isNull();
		assertThat(limitOf(owner, variable.key())).as("the limit after the last change").isNull();
	}

	/** No workflow has a key of the lists: core gives the errors of the fields before it looks for the workflows. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("limitsThatBreakARule")
	void makeAndChangeNameTheFieldAndKeepNothingWhenTheLimitBreaksARule(String form, String limitJson,
			String problem) {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner, GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5"));
		Document before = storage.variable(variable.key());
		ObjectNode body = GlobalVariableRequests.body(GlobalVariableRequests.aName(), "7");
		body.set("workflows", GlobalVariableRequests.json(limitJson));

		MvcTestResult make = GlobalVariableRequests.make(mvc, owner.sessionJwt(), body.toString());
		MvcTestResult change = change(owner, variable, FIRST_ETAG,
				"{ \"value\": 7, \"workflows\": " + limitJson + " }");

		for (MvcTestResult refused : List.of(make, change)) {
			LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, INVALID_FIELDS);
			assertThat(JsonPath.<List<Map<String, Object>>>read(LoginRequests.bodyOf(refused), "$.errors"))
				.as("the errors").containsExactly(Map.of("field", "workflows", "problem", problem));
		}
		assertThat(variablesOf(owner)).as("the global variables of the owner").isEqualTo(1);
		assertThat(storage.variable(variable.key())).as("the stored global variable").isEqualTo(before);
	}

	static Stream<Arguments> limitsThatBreakARule() {
		String keys = IntStream.rangeClosed(0, LARGEST_LIMIT)
			.mapToObj(number -> "\"workflow-" + number + "\"")
			.collect(Collectors.joining(", ", "[ ", " ]"));
		return Stream.of(arguments("no workflow key", "[]", "outside-limits"),
				arguments("101 workflow keys", keys, "outside-limits"),
				arguments("a text", "\"4d1e90\"", "wrong-type"),
				arguments("an object", "{ \"key\": \"4d1e90\" }", "wrong-type"),
				arguments("a number in the list", "[ \"4d1e90\", 42 ]", "wrong-type"),
				arguments("a null in the list", "[ \"4d1e90\", null ]", "wrong-type"));
	}

	@Test
	void makeKeepsTheLimitWhenItHas100WorkflowKeys() {
		LoggedInUser owner = aMember();
		String[] keys = IntStream.rangeClosed(1, LARGEST_LIMIT)
			.mapToObj(number -> makeWorkflow(owner, "Sync tickets " + number))
			.toArray(String[]::new);

		Made variable = makeLimited(owner, keys);

		assertThat(limitOf(owner, variable.key())).as("the workflow limit").containsExactlyInAnyOrder(keys);
	}

	/**
	 * 1 list has a workflow of the sender and a key that no workflow has, and the other one has a workflow of another
	 * OpenCelium user in its place. The 2 responses are equal, so they do not show that the workflow exists.
	 */
	@Test
	void makeAndChangeGiveNotFoundAndKeepNothingWhenAWorkflowKeyIsUnknownOrItsWorkflowHasNoAccessForTheSender() {
		LoggedInUser owner = aMember();
		String own = makeWorkflow(owner, "Sync tickets");
		String ofAnother = makeWorkflow(aMember(), "Close tickets");
		Made variable = makeVariable(owner, GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5"));
		Document before = storage.variable(variable.key());
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult makeWithUnknown = makeSecretLimitedTo(owner, own, UNKNOWN_KEY);
		MvcTestResult makeWithAnother = makeSecretLimitedTo(owner, own, ofAnother);
		MvcTestResult changeToUnknown = change(owner, variable, FIRST_ETAG,
				GlobalVariableRequests.limitChange(own, UNKNOWN_KEY));
		MvcTestResult changeToAnother = change(owner, variable, FIRST_ETAG,
				GlobalVariableRequests.limitChange(own, ofAnother));

		assertUnknownWorkflow(makeWithUnknown, "the make with an unknown key");
		assertUnknownWorkflow(changeToUnknown, "the change with an unknown key");
		assertUnknownWorkflow(makeWithAnother, "the make with the workflow of another user");
		assertUnknownWorkflow(changeToAnother, "the change with the workflow of another user");
		assertThat(LoginRequests.bodyOf(makeWithAnother)).as("the body of the make")
			.isEqualTo(LoginRequests.bodyOf(makeWithUnknown));
		assertThat(LoginRequests.bodyOf(changeToAnother)).as("the body of the change")
			.isEqualTo(LoginRequests.bodyOf(changeToUnknown));
		assertThat(variablesOf(owner)).as("the global variables of the owner").isEqualTo(1);
		assertThat(storage.variable(variable.key())).as("the stored global variable").isEqualTo(before);
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	/** The tenant admin has access to each workflow of the tenant. */
	@Test
	void changeGivesOkWhenTheTenantAdminAddsAWorkflowOfAnotherOwner() {
		LoggedInUser owner = aMember();
		String ofAnother = makeWorkflow(aMember(), "Close tickets");
		Made variable = makeVariable(owner, GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5"));

		MvcTestResult change = GlobalVariableRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				variable.key(), FIRST_ETAG, GlobalVariableRequests.limitChange(ofAnother));

		assertThat(change).as("the change of the tenant admin").hasStatusOk();
		assertThat(limitOf(owner, variable.key())).as("the workflow limit").containsExactly(ofAnother);
	}

	/**
	 * The editor has no access to the workflow of the owner, but the workflow limit has its key already. After the delete
	 * of that workflow, its key is unknown and still not new.
	 */
	@Test
	void changeNeedsNoAccessToAWorkflowKeyThatTheLimitHasAlready() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String ofTheOwner = makeWorkflow(owner, "Sync tickets");
		String ofTheEditor = makeWorkflow(editor, "Close tickets");
		String ofAnother = makeWorkflow(aMember(), "Report tickets");
		Made variable = makeLimited(owner, ofTheOwner);
		share(owner, variable, editor, "edit");

		MvcTestResult withItsOwn = change(editor, variable, FIRST_ETAG,
				GlobalVariableRequests.limitChange(ofTheOwner, ofTheEditor));
		MvcTestResult withAnother = change(editor, variable, SECOND_ETAG,
				GlobalVariableRequests.limitChange(ofTheOwner, ofTheEditor, ofAnother));
		deleteWorkflow(owner, ofTheOwner);
		MvcTestResult afterTheDelete = change(editor, variable, SECOND_ETAG,
				"{ \"value\": 7, \"workflows\": [ \"" + ofTheOwner + "\" ] }");

		assertThat(withItsOwn).as("the change that adds the workflow of the editor").hasStatusOk();
		assertThat(GlobalVariableRequests.workflowsOf(withItsOwn)).as("the workflow limit")
			.containsExactlyInAnyOrder(ofTheOwner, ofTheEditor);
		assertUnknownWorkflow(withAnother, "the change that adds the workflow of another user");
		assertThat(afterTheDelete).as("the change after the delete of the workflow").hasStatusOk();
		assertThat(limitOf(editor, variable.key())).as("the workflow limit after the last change")
			.containsExactly(ofTheOwner);
	}

	/** A workflow uses the global variable, and it is in none of the new workflow limits. */
	@Test
	void changeExaminesTheRevisionNumberThenTheFieldsThenTheWorkflowKeysAndThenTheUse() {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner, GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5"));
		String using = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflowNaming("Sync tickets", variable.name())));
		String other = makeWorkflow(owner, "Close tickets");
		String withAnUnknownKey = GlobalVariableRequests.limitChange(UNKNOWN_KEY);

		MvcTestResult anotherRevision = change(owner, variable, "\"7\"", withAnUnknownKey);
		MvcTestResult badName = change(owner, variable, FIRST_ETAG,
				"{ \"name\": \"1team\", \"workflows\": [ \"" + UNKNOWN_KEY + "\" ] }");
		MvcTestResult unknownKey = change(owner, variable, FIRST_ETAG, withAnUnknownKey);
		MvcTestResult ownKey = change(owner, variable, FIRST_ETAG, GlobalVariableRequests.limitChange(other));

		LoginRequests.assertProblem(anotherRevision, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		LoginRequests.assertProblem(badName, HttpStatus.BAD_REQUEST, INVALID_FIELDS);
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(badName), "$.errors[*].field"))
			.as("the fields of the errors").containsExactly("name");
		assertUnknownWorkflow(unknownKey, "the change with an unknown key");
		GlobalVariableRequests.assertInUse(ownKey, Map.of(using, "Sync tickets"), 0);
	}

	@Test
	void changeGivesInUseForEachLimitUntilTheConnectorThatUsesTheVariableIsDeleted() {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner, GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5"));
		String using = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflowNaming("Sync tickets", variable.name())));
		String other = makeWorkflow(owner, "Close tickets");
		String connector = makeConnectorNaming(owner, "Desk Prod", variable.name());
		Document before = storage.variable(variable.key());

		MvcTestResult withTheWorkflow = change(owner, variable, FIRST_ETAG, GlobalVariableRequests.limitChange(using));
		MvcTestResult withAnother = change(owner, variable, FIRST_ETAG, GlobalVariableRequests.limitChange(other));
		Document afterTheRefusals = storage.variable(variable.key());
		assertThat(ConnectorRequests.delete(mvc, owner.sessionJwt(), connector)).as("the delete of the connector")
			.hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult withoutTheConnector = change(owner, variable, FIRST_ETAG,
				GlobalVariableRequests.limitChange(using));

		GlobalVariableRequests.assertInUse(withTheWorkflow, Map.of(), Map.of(connector, "Desk Prod"), 0);
		GlobalVariableRequests.assertInUse(withAnother, Map.of(using, "Sync tickets"),
				Map.of(connector, "Desk Prod"), 0);
		assertThat(afterTheRefusals).as("the stored global variable after the refused changes").isEqualTo(before);
		assertThat(withoutTheConnector).as("the change without the connector").hasStatusOk();
		assertThat(limitOf(owner, variable.key())).as("the workflow limit").containsExactly(using);
	}

	/** A save of a connector at the same time as the change of the workflow limit can give this state. */
	@Test
	void changeGivesInUseOnlyForAnotherLimitWhenAConnectorUsesAVariableThatHasALimit() {
		LoggedInUser owner = aMember();
		String ofTheLimit = makeWorkflow(owner, "Sync tickets");
		String other = makeWorkflow(owner, "Close tickets");
		Made removed = makeVariable(owner, GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5"));
		String connector = makeConnectorNaming(owner, "Desk Prod", removed.name());
		StoredGlobalVariables.remove(mongo, removed.key());
		Made variable = makeVariable(owner, GlobalVariableRequests.limitedBody(removed.name(), "5", ofTheLimit));

		MvcTestResult newValue = change(owner, variable, FIRST_ETAG, "{ \"value\": 7 }");
		MvcTestResult sameLimit = change(owner, variable, SECOND_ETAG,
				"{ \"value\": 8, \"workflows\": [ \"" + ofTheLimit + "\" ] }");
		Document before = storage.variable(variable.key());
		MvcTestResult anotherLimit = change(owner, variable, THIRD_ETAG, GlobalVariableRequests.limitChange(other));

		assertThat(newValue).as("the change of only the value").hasStatusOk();
		assertThat(sameLimit).as("the change that repeats the limit").hasStatusOk();
		assertThat(GlobalVariableRequests.valueOf(sameLimit)).as("the value")
			.isEqualTo(GlobalVariableRequests.json("8"));
		assertThat(GlobalVariableRequests.workflowsOf(sameLimit)).as("the workflow limit").containsExactly(ofTheLimit);
		GlobalVariableRequests.assertInUse(anotherLimit, Map.of(), Map.of(connector, "Desk Prod"), 0);
		assertThat(storage.variable(variable.key())).as("the stored global variable").isEqualTo(before);
	}

	@Test
	void changeExaminesTheRevisionNumberAndTheWorkflowKeysBeforeTheConnectorsThatUseTheVariable() {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner, GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5"));
		String workflow = makeWorkflow(owner, "Sync tickets");
		String connector = makeConnectorNaming(owner, "Desk Prod", variable.name());

		MvcTestResult anotherRevision = change(owner, variable, "\"7\"", GlobalVariableRequests.limitChange(workflow));
		MvcTestResult unknownKey = change(owner, variable, FIRST_ETAG,
				GlobalVariableRequests.limitChange(UNKNOWN_KEY));
		MvcTestResult ownKey = change(owner, variable, FIRST_ETAG, GlobalVariableRequests.limitChange(workflow));

		LoginRequests.assertProblem(anotherRevision, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		assertUnknownWorkflow(unknownKey, "the change with an unknown key");
		for (MvcTestResult refused : List.of(anotherRevision, unknownKey)) {
			assertThat(refused).bodyJson().doesNotHavePath("$.connectors").doesNotHavePath("$.hidden");
		}
		GlobalVariableRequests.assertInUse(ownKey, Map.of(), Map.of(connector, "Desk Prod"), 0);
	}

	/** The workflow exists before the workflow limit, because a make of a workflow has no key for the limit. */
	@Test
	void changeAndPatchKeepTheReferenceWithoutAWarningWhenTheLimitHasTheWorkflow() {
		LoggedInUser owner = aMember();
		String first = makeWorkflow(owner, "Sync tickets");
		String second = makeWorkflow(owner, "Close tickets");
		Made variable = makeLimited(owner, first, second);
		String workflow = workflowNaming("Sync tickets", variable.name());

		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), withKey(workflow, first));
		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), first, FIRST_ETAG, workflow);
		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), second, FIRST_ETAG,
				patchTo(variable.name()));

		assertThat(check).as("the check").hasStatusOk();
		assertThat(findings(check, "errors")).as("the errors of the check").isEmpty();
		assertThat(findings(check, "warnings")).as("the warnings of the check").isEmpty();
		for (MvcTestResult save : List.of(change, patch)) {
			assertThat(save).as("the save of a workflow of the limit").hasStatusOk();
			assertThat(findings(save, "warnings")).as("the warnings of the save").isEmpty();
			assertThat(save).bodyJson().extractingPath("$.draft.nodes.request_1.request.body")
				.isEqualTo("{#global." + variable.name() + "}");
		}
	}

	/** The check without a workflow key is the check of a make. The sender owns the global variable and each workflow. */
	@Test
	void makeAndChangeAndPatchAndCheckGiveTheErrorAtTheTextAndKeepNothingWhenTheLimitDoesNotHaveTheWorkflow() {
		LoggedInUser owner = aMember();
		Made variable = makeLimited(owner, makeWorkflow(owner, "Sync tickets"));
		String other = makeWorkflow(owner, "Close tickets");
		String workflow = workflowNaming("Report tickets", variable.name());

		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), workflow);
		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), other, FIRST_ETAG, workflow);
		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), other, FIRST_ETAG,
				patchTo(variable.name()));
		MvcTestResult checkOfAMake = WorkflowRequests.check(mvc, owner.sessionJwt(), workflow);
		MvcTestResult checkOfAChange = WorkflowRequests.check(mvc, owner.sessionJwt(), withKey(workflow, other));

		for (MvcTestResult save : List.of(make, change, patch)) {
			LoginRequests.assertProblem(save, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
			assertThat(findings(save, "errors")).as("the errors of the save").containsExactly(atTheBody(OUTSIDE_LIMIT));
		}
		for (MvcTestResult check : List.of(checkOfAMake, checkOfAChange)) {
			assertThat(check).as("the check").hasStatusOk();
			assertThat(findings(check, "errors")).as("the errors of the check")
				.containsExactly(atTheBody(OUTSIDE_LIMIT));
		}
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(make), "$.errors[*].message"))
			.as("the message of the error").singleElement().satisfies(
					message -> assertThat(message).isNotBlank().doesNotContain(variable.name()));
		assertThat(WorkflowRequests.entriesOf(WorkflowRequests.list(mvc, owner.sessionJwt())))
			.as("the names of the workflows").extracting(entry -> entry.get("name"))
			.containsExactlyInAnyOrder("Sync tickets", "Close tickets");
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), other);
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the workflow")
			.containsExactly(FIRST_ETAG);
	}

	/** After the delete, no workflow uses the global variable, so its owner can delete it too. */
	@Test
	void noWorkflowCanUseTheVariableWhenTheOnlyWorkflowOfTheLimitIsDeleted() {
		LoggedInUser owner = aMember();
		String deleted = makeWorkflow(owner, "Sync tickets");
		String other = makeWorkflow(owner, "Close tickets");
		Made variable = makeLimited(owner, deleted);
		assertThat(WorkflowRequests.change(mvc, owner.sessionJwt(), deleted, FIRST_ETAG,
				workflowNaming("Sync tickets", variable.name())))
			.as("the change of the workflow of the limit").hasStatusOk();

		deleteWorkflow(owner, deleted);
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflowNaming("Sync tickets", variable.name()));
		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), other, FIRST_ETAG,
				workflowNaming("Close tickets", variable.name()));

		for (MvcTestResult save : List.of(make, change)) {
			LoginRequests.assertProblem(save, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
			assertThat(findings(save, "errors")).as("the errors of the save").containsExactly(atTheBody(OUTSIDE_LIMIT));
		}
		assertThat(limitOf(owner, variable.key())).as("the workflow limit").containsExactly(deleted);
		assertThat(GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable.key())).as("the delete")
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	/**
	 * The workflow of the sender is in the first workflow limit and not in the second one. With the access level view, the
	 * 2 responses are the response for an unknown name, so they show neither workflow limit.
	 */
	@Test
	void saveGivesTheErrorOfTheLimitOnlyWhenTheSenderHasTheAccessLevelExecute() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String ofTheSender = makeWorkflow(sender, "Close tickets");
		Made inside = makeVariable(owner, GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5"));
		assertThat(GlobalVariableRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), inside.key(),
				FIRST_ETAG, GlobalVariableRequests.limitChange(ofTheSender)))
			.as("the workflow limit of the tenant admin").hasStatusOk();
		Made outside = makeLimited(owner, makeWorkflow(owner, "Sync tickets"));
		share(owner, inside, sender, "view");
		share(owner, outside, sender, "view");

		MvcTestResult insideWithView = saveNaming(sender, ofTheSender, inside.name());
		MvcTestResult outsideWithView = saveNaming(sender, ofTheSender, outside.name());
		MvcTestResult unknown = saveNaming(sender, ofTheSender, GlobalVariableRequests.aName());
		share(owner, outside, sender, "execute");
		MvcTestResult outsideWithExecute = saveNaming(sender, ofTheSender, outside.name());

		LoginRequests.assertProblem(insideWithView, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(insideWithView, "errors")).as("the errors with view")
			.containsExactly(atTheBody(NOT_USABLE));
		assertThat(LoginRequests.bodyOf(insideWithView)).as("the response with view, inside the limit")
			.isEqualTo(LoginRequests.bodyOf(unknown));
		assertThat(LoginRequests.bodyOf(outsideWithView)).as("the response with view, outside the limit")
			.isEqualTo(LoginRequests.bodyOf(unknown));
		LoginRequests.assertProblem(outsideWithExecute, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(outsideWithExecute, "errors")).as("the errors with execute")
			.containsExactly(atTheBody(OUTSIDE_LIMIT));
	}

	/**
	 * Core refuses a workflow limit without a workflow that uses the global variable. So the workflow gets the reference
	 * while a global variable without a workflow limit has the name, and a limited one then has the name.
	 */
	@Test
	void readAndChangeGiveAWarningForANodeWithoutAChangeAndAnErrorForAChangedNodeWhenTheLimitDoesNotHaveTheWorkflow() {
		LoggedInUser owner = aMember();
		String ofTheLimit = makeWorkflow(owner, "Close tickets");
		Made removed = makeVariable(owner, GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5"));
		String workflow = workflowNaming("Sync tickets", removed.name());
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
		StoredGlobalVariables.remove(mongo, removed.key());
		Made variable = makeVariable(owner,
				GlobalVariableRequests.limitedBody(removed.name(), "5", ofTheLimit));

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		MvcTestResult withoutAChange = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, workflow);
		MvcTestResult withAChange = WorkflowRequests.change(mvc, owner.sessionJwt(), key, SECOND_ETAG,
				workflow.replace("/tickets\"", "/reports\""));
		MvcTestResult withTheWorkflow = change(owner, variable, FIRST_ETAG,
				GlobalVariableRequests.limitChange(ofTheLimit, key));
		MvcTestResult lastRead = WorkflowRequests.read(mvc, owner.sessionJwt(), key);

		for (MvcTestResult response : List.of(read, withoutAChange)) {
			assertThat(response).as("the read, and the change without a changed node").hasStatusOk();
			assertThat(findings(response, "warnings")).as("the warnings").containsExactly(atTheBody(OUTSIDE_LIMIT));
		}
		LoginRequests.assertProblem(withAChange, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(withAChange, "errors")).as("the errors").containsExactly(atTheBody(OUTSIDE_LIMIT));
		assertThat(withTheWorkflow).as("the change of the limit").hasStatusOk();
		assertThat(findings(lastRead, "warnings")).as("the warnings with the workflow in the limit").isEmpty();
	}

	/** The same code as the workflow endpoints give, and not the one for a missing global variable. */
	private static void assertUnknownWorkflow(MvcTestResult response, String description) {
		assertThat(response).as(description).hasStatus(HttpStatus.NOT_FOUND);
		LoginRequests.assertProblem(response, HttpStatus.NOT_FOUND, "workflow-not-found");
	}

	private MvcTestResult change(LoggedInUser sender, Made variable, String ifMatch, String body) {
		return GlobalVariableRequests.change(mvc, sender.sessionJwt(), variable.key(), ifMatch, body);
	}

	/** Changes the stored workflow, which has the revision number 1, to a workflow with a reference to the name. */
	private MvcTestResult saveNaming(LoggedInUser sender, String workflowKey, String name) {
		return WorkflowRequests.change(mvc, sender.sessionJwt(), workflowKey, FIRST_ETAG,
				workflowNaming("Close tickets", name));
	}

	/** Makes a workflow without a reference, and gives its workflow key. */
	private String makeWorkflow(LoggedInUser owner, String name) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withRequestBody(name, "\"No reference\"")));
	}

	private String makeConnectorNaming(LoggedInUser owner, String name, String variable) {
		return ConnectorRequests.makeFromTheConnectorDesk(mvc, owner,
				ConnectorRequests.uploadTheConnectorDesk(mvc, owner), name,
				Map.of("team", "{#global." + variable + "}"));
	}

	private void deleteWorkflow(LoggedInUser owner, String key) {
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), key)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	/** A workflow with 1 node, the raw request {@code request_1}, whose body is a reference to the global variable. */
	private static String workflowNaming(String workflowName, String variable) {
		return WorkflowFixture.withRequestBody(workflowName, "\"{#global." + variable + "}\"");
	}

	/** The JSON Patch that gives the raw request of a workflow the body with the reference to the global variable. */
	private static String patchTo(String variable) {
		return """
				[ { "op": "replace", "path": "/draft/nodes/request_1/request/body", "value": "{#global.NAME}" } ]
				""".replace("NAME", variable);
	}

	/** The body of a check for a change of the stored workflow. */
	private static String withKey(String workflow, String key) {
		return ((ObjectNode) GlobalVariableRequests.json(workflow)).put("key", key).toString();
	}

	private Made makeVariable(LoggedInUser owner, ObjectNode body) {
		return new Made(body.get("name").stringValue(), GlobalVariableRequests.keyOf(
				GlobalVariableRequests.make(mvc, owner.sessionJwt(), body.toString())));
	}

	private Made makeLimited(LoggedInUser owner, String... workflowKeys) {
		return makeVariable(owner,
				GlobalVariableRequests.limitedBody(GlobalVariableRequests.aName(), "5", workflowKeys));
	}

	/** A make of a secret global variable with a workflow limit, whose secret must not stay when core refuses it. */
	private MvcTestResult makeSecretLimitedTo(LoggedInUser owner, String... workflowKeys) {
		ObjectNode body = GlobalVariableRequests.secretBody(GlobalVariableRequests.aName(),
				"Key-" + UUID.randomUUID(), ADDRESS);
		body.set("workflows", GlobalVariableRequests.json(GlobalVariableRequests.limitChange(workflowKeys))
			.get("workflows"));
		return GlobalVariableRequests.make(mvc, owner.sessionJwt(), body.toString());
	}

	private void share(LoggedInUser owner, Made variable, LoggedInUser user, String level) {
		assertThat(GlobalVariableRequests.share(mvc, owner.sessionJwt(), variable.key(),
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level)))
			.as("the share with the access level %s", level).hasStatusOk();
	}

	/** The workflow limit that a read shows; {@code null} for a global variable without one. */
	private List<String> limitOf(LoggedInUser reader, String key) {
		MvcTestResult read = GlobalVariableRequests.read(mvc, reader.sessionJwt(), key);
		assertThat(read).as("the read of the global variable").hasStatusOk();
		return GlobalVariableRequests.workflowsOf(read);
	}

	/** Each error or each warning of the response: the alias, the JSON Pointer and the code. */
	private static List<Tuple> findings(MvcTestResult response, String field) {
		return JsonPath.<List<Map<String, Object>>>read(LoginRequests.bodyOf(response), "$." + field)
			.stream()
			.map(finding -> tuple(finding.get("alias"), finding.get("path"), finding.get("code")))
			.toList();
	}

	/** The error or the warning with the code at the body of the raw request. */
	private static Tuple atTheBody(String code) {
		return tuple("request_1", "/draft/nodes/request_1/request/body", code);
	}

	private long variablesOf(LoggedInUser owner) {
		return mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.countDocuments(new Document("owner", owner.userId()));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** A global variable of a make: the name in a reference, and the key in the path of an endpoint. */
	private record Made(String name, String key) {

	}

}
