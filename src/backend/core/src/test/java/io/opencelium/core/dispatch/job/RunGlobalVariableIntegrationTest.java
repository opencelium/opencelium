package io.opencelium.core.dispatch.job;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.json.JSONException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.tenant.TenantDocument;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * At the turn of a run, core examines each global variable that a node names for the owner of the workflow. The error
 * {@code global-variable-not-usable} has 1 meaning for the run and 3 causes: no global variable of the tenant has the name,
 * the owner has no {@code execute} on it, or its workflow limit does not have the workflow. It has the alias of the node
 * and the JSON Pointer of the text with the reference, and it comes together with the errors of the connectors, 100 errors
 * or less. Its message has the name of the global variable, and it is the same for each cause, so it does not tell whether
 * the global variable exists. The run record shows no value of a global variable.
 * <p>
 * In each test, the owner of the workflow does not own the global variable that gives an error. The owner makes the workflow
 * while it can use the global variable, and the state of the global variable then changes. A request cannot give each of
 * these states, because core refuses some changes of a global variable that a workflow uses, but a save at the same time as
 * such a change can.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunGlobalVariableIntegrationTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunGlobalVariableIntegrationTest.class, () -> dataDir);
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

	private LoggedInUser owner;

	private LoggedInUser variableOwner;

	/** The name of a global variable of {@link #variableOwner} on which {@link #owner} has {@code execute}. */
	private String name;

	private String variable;

	private final String value = "Support-" + UUID.randomUUID();

	@BeforeEach
	void makeAGlobalVariableThatTheOwnerOfTheWorkflowCanUse() {
		owner = aMember();
		variableOwner = aMember();
		name = GlobalVariableRequests.aName();
		variable = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, variableOwner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"" + value + "\"").toString()));
		share("execute");
	}

	@Test
	void startNamesTheGlobalVariableAndEachNodeOfTheTwoConnectorsWhenTheOwnerLostExecuteOnAllOfThem()
			throws JSONException {
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, variableOwner);
		String tickets = ConnectorRequests.makeFromTheConnectorDesk(mvc, variableOwner, invoker, "Desk Tickets");
		String objects = ConnectorRequests.makeFromTheConnectorDesk(mvc, variableOwner, invoker, "Desk Objects");
		ConnectorRequests.shareEach(mvc, mongo, variableOwner, owner, "execute", tickets, objects);
		ObjectNode workflow = WorkflowFixture.withEachNodeType(tickets, objects);
		((ObjectNode) workflow.at("/draft/nodes/request_1/request")).putObject("header").put("X-Team", reference());
		String key = make(workflow);
		ConnectorRequests.shareEach(mvc, mongo, variableOwner, owner, "none", tickets, objects);
		share("none");

		Map<String, Object> run = startAndAwaitTheEnd(owner, key);

		RunAssertions.assertFailed(run, """
				[
				  { "code": "connector-not-usable", "alias": "getTickets_1",
				    "path": "/draft/nodes/getTickets_1/connector" },
				  { "code": "connector-not-usable", "alias": "createCI_1", "path": "/draft/nodes/createCI_1/connector" },
				  { "code": "connector-not-usable", "alias": "updateTicket_1",
				    "path": "/draft/nodes/updateTicket_1/connector" },
				  { "code": "global-variable-not-usable", "alias": "request_1",
				    "path": "/draft/nodes/request_1/request/header/X-Team" }
				]
				""");
		MvcTestResult read = RunRequests.read(mvc, owner.sessionJwt(), (String) run.get("run"));
		assertThat(read).as("the read of the owner").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read of the owner").isEqualTo(run);
	}

	/** The states of a global variable that the workflow cannot use. */
	enum NotUsable {

		/** Without an ACL entry for the owner of the workflow. */
		WITHOUT_ACCESS,

		/** The access level {@code view} is below {@code execute}. */
		WITH_VIEW_ONLY,

		UNKNOWN,

		/** The test moves the stored global variable, because the self-host mode has only 1 tenant. */
		IN_ANOTHER_TENANT,

		OUTSIDE_THE_WORKFLOW_LIMIT

	}

	/** The node {@code request_2} names a global variable that the owner can use, so it has no error. */
	@ParameterizedTest
	@EnumSource
	void startNamesOnlyTheNodeOfTheGlobalVariableThatTheWorkflowCannotUse(NotUsable state) throws JSONException {
		String usable = GlobalVariableRequests.aName();
		GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(usable, "5").toString()));
		String key = make(WorkflowFixture.withNodes(Map.of("request_1", requestWithTheHeader(reference()), "request_2",
				requestWithTheHeader("{#global." + usable + "}"))));
		StoredGlobalVariables stored = new StoredGlobalVariables(mongo, tenantRunner, secrets);
		switch (state) {
			case WITHOUT_ACCESS -> share("none");
			case WITH_VIEW_ONLY -> share("view");
			case UNKNOWN -> StoredGlobalVariables.remove(mongo, variable);
			case IN_ANOTHER_TENANT -> stored.setField(variable, TenantDocument.TENANT_ID, "another-tenant");
			case OUTSIDE_THE_WORKFLOW_LIMIT -> stored.setField(variable, "workflows", List.of("another-workflow"));
		}

		Map<String, Object> run = startAndAwaitTheEnd(owner, key);

		RunAssertions.assertFailed(run, """
				[
				  { "code": "global-variable-not-usable", "alias": "request_1",
				    "path": "/draft/nodes/request_1/request/header/X-Team" }
				]
				""");
		assertThat(run.toString()).as("the run record, without the value").doesNotContain(value);
		assertThat(messagesOf(run)).as("the message with the name").singleElement().asString().contains(name);
		if (state != NotUsable.UNKNOWN) {
			StoredGlobalVariables.remove(mongo, variable);
		}
		assertThat(messagesOf(run)).as("the message, which is the one of a name that no global variable has")
			.isEqualTo(messagesOf(startAndAwaitTheEnd(owner, key)));
	}

	/** The 2 errors have 1 place, so only the name in the message tells them apart. */
	@Test
	void startNamesEachGlobalVariableOneTimeWhenOneTextNamesTwoThatAreNotUsable() throws JSONException {
		String otherName = GlobalVariableRequests.aName();
		String other = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, variableOwner.sessionJwt(),
				GlobalVariableRequests.body(otherName, "5").toString()));
		GlobalVariableRequests.shareWith(mvc, mongo, variableOwner, owner, "execute", other);
		String key = make(WorkflowFixture.withNode("request_1",
				requestWithTheHeader(reference() + " {#global." + otherName + "} " + reference())));
		share("none");
		GlobalVariableRequests.shareWith(mvc, mongo, variableOwner, owner, "none", other);

		Map<String, Object> run = startAndAwaitTheEnd(owner, key);

		RunAssertions.assertFailed(run, """
				[
				  { "code": "global-variable-not-usable", "alias": "request_1",
				    "path": "/draft/nodes/request_1/request/header/X-Team" },
				  { "code": "global-variable-not-usable", "alias": "request_1",
				    "path": "/draft/nodes/request_1/request/header/X-Team" }
				]
				""");
		assertThat(messagesOf(run)).as("the message for the first name").filteredOn(text -> text.contains(name))
			.singleElement().asString().doesNotContain(otherName);
		assertThat(messagesOf(run)).as("the message for the second name")
			.filteredOn(text -> text.contains(otherName)).hasSize(1);
	}

	/** The sender owns the global variable. A run uses only the access levels of the owner of the workflow. */
	@Test
	void startNamesTheGlobalVariableWhenTheSenderCanUseItAndTheOwnerCannot() throws JSONException {
		String key = make(WorkflowFixture.withNode("request_1", requestWithTheHeader(reference())));
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, variableOwner), "execute")))
			.as("the share of the workflow").hasStatusOk();
		share("none");

		Map<String, Object> run = startAndAwaitTheEnd(variableOwner, key);

		RunAssertions.assertFailed(run, """
				[
				  { "code": "global-variable-not-usable", "alias": "request_1",
				    "path": "/draft/nodes/request_1/request/header/X-Team" }
				]
				""");
	}

	/**
	 * Each text has 1 error, also in an input of a script and in an expression. A reference in a quoted text of an
	 * expression is only a text, so the body field {@code quoted} has no error.
	 */
	@Test
	void startNamesEachTextWithTheReferenceWhenTheReferenceIsAtEachPlaceOfANode() throws JSONException {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/{#global.NAME}/tickets/:id",
				  "contentType": "application/json; charset={#global.NAME}",
				  "request": { "path": { "id": "{#global.NAME}" }, "query": { "team": "{#global.NAME}" },
				    "header": { "X-Team": "At most {#global.NAME}" },
				    "body": { "list": [ 1, { "a/b": "{#global.NAME.$}" } ],
				      "max": { "$oc_expr": "{#global.NAME} orElse 2" },
				      "min": { "$oc_script": { "inputs": { "team": "{#global.NAME}" }, "code": "return 2;" } },
				      "quoted": { "$oc_expr": "'{#global.NAME}' == 'x'" } } } }
				""");
		nodes.put("operation_1", """
				{ "type": "operation", "connector": "KEY", "method": "GET", "url": "{url}/tickets",
				  "request": { "query": { "team": "{#global.NAME}" } } }
				""".replace("KEY", ConnectorRequests.makeWithANewInvoker(mvc, owner)));
		nodes.put("if_1", "{ \"type\": \"if\", \"condition\": \"{#global.NAME} == 'x'\" }");
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#global.NAME}\" }");
		nodes.put("script_1",
				"{ \"type\": \"script\", \"inputs\": { \"team\": \"{#global.NAME}\" }, \"code\": \"return 5;\" }");
		nodes.replaceAll((_, node) -> node.replace("NAME", name));
		String key = make(WorkflowFixture.withNodes(nodes));
		share("none");

		Map<String, Object> run = startAndAwaitTheEnd(owner, key);

		RunAssertions.assertFailed(run, """
				[
				  { "code": "global-variable-not-usable", "alias": "request_1", "path": "/draft/nodes/request_1/url" },
				  { "code": "global-variable-not-usable", "alias": "request_1",
				    "path": "/draft/nodes/request_1/contentType" },
				  { "code": "global-variable-not-usable", "alias": "request_1",
				    "path": "/draft/nodes/request_1/request/path/id" },
				  { "code": "global-variable-not-usable", "alias": "request_1",
				    "path": "/draft/nodes/request_1/request/query/team" },
				  { "code": "global-variable-not-usable", "alias": "request_1",
				    "path": "/draft/nodes/request_1/request/header/X-Team" },
				  { "code": "global-variable-not-usable", "alias": "request_1",
				    "path": "/draft/nodes/request_1/request/body/list/1/a~1b" },
				  { "code": "global-variable-not-usable", "alias": "request_1",
				    "path": "/draft/nodes/request_1/request/body/max/$oc_expr" },
				  { "code": "global-variable-not-usable", "alias": "request_1",
				    "path": "/draft/nodes/request_1/request/body/min/$oc_script/inputs/team" },
				  { "code": "global-variable-not-usable", "alias": "operation_1",
				    "path": "/draft/nodes/operation_1/request/query/team" },
				  { "code": "global-variable-not-usable", "alias": "if_1", "path": "/draft/nodes/if_1/condition" },
				  { "code": "global-variable-not-usable", "alias": "loop_1", "path": "/draft/nodes/loop_1/items" },
				  { "code": "global-variable-not-usable", "alias": "script_1",
				    "path": "/draft/nodes/script_1/inputs/team" }
				]
				""");
	}

	/** Each of the 60 nodes has 2 errors, so neither the connectors nor the global variables alone give 100. */
	@Test
	void startGivesOneHundredErrorsTogetherWhenTheOwnerCannotUseTheConnectorAndTheGlobalVariableOf60Nodes() {
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, variableOwner);
		ConnectorRequests.shareEach(mvc, mongo, variableOwner, owner, "execute", connector);
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int number = 1; number <= 60; number++) {
			nodes.put("getTickets_" + number, """
					{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/tickets",
					  "request": { "header": { "X-Team": "%s" } } }
					""".formatted(connector, reference()));
		}
		String key = make(WorkflowFixture.withNodes(nodes));
		ConnectorRequests.shareEach(mvc, mongo, variableOwner, owner, "none", connector);
		share("none");

		List<Map<String, Object>> errors = RunAssertions.errorsOfAFailed(startAndAwaitTheEnd(owner, key));

		assertThat(errors).as("the errors of the run").hasSize(100);
		assertThat(errors).extracting(error -> error.get("code") + " " + error.get("alias")).as("the errors of the run")
			.doesNotHaveDuplicates();
		assertThat(errors).extracting(error -> error.get("code")).as("the codes of the errors")
			.containsOnly("connector-not-usable", "global-variable-not-usable");
	}

	/** The message of each error of the run, which must be failed. */
	private static List<String> messagesOf(Map<String, Object> run) {
		return RunAssertions.errorsOfAFailed(run).stream().map(error -> (String) error.get("message")).toList();
	}

	private String reference() {
		return "{#global." + name + "}";
	}

	private static String requestWithTheHeader(String value) {
		return """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets",
				  "request": { "header": { "X-Team": "%s" } } }
				""".formatted(value);
	}

	/** Gives the owner of the workflow the access level on the global variable. */
	private void share(String level) {
		GlobalVariableRequests.shareWith(mvc, mongo, variableOwner, owner, level, variable);
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	private Map<String, Object> startAndAwaitTheEnd(LoggedInUser sender, String key) {
		return RunRequests.startAndAwaitTheEnd(mvc, sender.sessionJwt(), key);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
