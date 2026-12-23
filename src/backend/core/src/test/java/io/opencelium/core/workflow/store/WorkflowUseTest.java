package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexField;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.authz.Roles;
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
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Each save of a workflow keeps the names of the global variables that its nodes name, in 1 field of its document. The
 * delete of a global variable finds the workflows that use it by this field:
 * <ul>
 * <li>A reference counts at each place of a node that can have one, and in each node type. A text that is no reference
 * does not count, for example in a description. In an expression, a reference in a quoted text does not count, and a
 * reference between 2 quoted texts counts.</li>
 * <li>A make, a change of the full workflow and a change of some parts each write the names of the changed nodes. A
 * workflow without the field, which an earlier version of core kept, needs 1 new save.</li>
 * <li>A workflow of another tenant does not count, and a name with other capital letters is another name.</li>
 * <li>After the delete of its owner, a workflow of the new owner still uses the global variable.</li>
 * </ul>
 * The collection of the workflows has an index on the tenant and this field, so the search reads no other workflow. The
 * tests find the field by its value, so its name is free.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowUseTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowUseTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** Each global variable has 1 reference in the workflow, each at another place. The Parallel has no text for one. */
	@Test
	void deleteGivesInUseForTheVariableOfEachReferenceWhenTheReferencesAreAtEachPlaceOfANode() {
		LoggedInUser owner = aMember();
		Map<String, Made> variables = new LinkedHashMap<>();
		for (String place : List.of("URL", "MEDIA_TYPE", "PATH", "QUERY", "HEADER", "NESTED", "EXPRESSION", "OPTIONAL",
				"OPERATION", "CONDITION", "ITEMS")) {
			variables.put(place, makeVariable(owner));
		}
		String request = """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/{#global.URL}/tickets/:id",
				  "contentType": "application/json; charset={#global.MEDIA_TYPE}",
				  "request": { "path": { "id": "{#global.PATH}" }, "query": { "limit": "{#global.QUERY}" },
				    "header": { "X-Limit": "At most {#global.HEADER}" },
				    "body": { "list": [ 1, { "a.b": "{#global.NESTED.$}" } ],
				      "max": { "$oc_expr": "{#global.EXPRESSION} orElse 2" }, "min": "{#global.OPTIONAL.$.min?}" } } }
				""";
		String operation = """
				{ "type": "operation", "connector": "KEY", "method": "GET", "url": "{url}/tickets",
				  "request": { "query": { "team": "{#global.OPERATION}" } } }
				""".replace("KEY", ConnectorRequests.makeWithANewInvoker(mvc, owner));
		String condition = "{ \"type\": \"if\", \"condition\": \"{#global.CONDITION} > 5\" }";
		String items = "{ \"type\": \"loop\", \"items\": \"{#global.ITEMS}\" }";
		for (Map.Entry<String, Made> variable : variables.entrySet()) {
			String place = "{#global." + variable.getKey();
			String name = "{#global." + variable.getValue().name();
			request = request.replace(place, name);
			operation = operation.replace(place, name);
			condition = condition.replace(place, name);
			items = items.replace(place, name);
		}
		String workflow = make(owner, WorkflowFixture
			.withNodes(Map.of("request_1", request, "operation_1", operation, "if_1", condition, "loop_1", items))
			.toString());

		variables.forEach((place, variable) -> GlobalVariableRequests.assertInUse(delete(owner, variable),
				Map.of(workflow, "Sync tickets"), 0));
	}

	/** Only the first global variable has a reference. The other names are in texts that are no reference to them. */
	@Test
	void deleteGivesNoContentOnlyForTheVariableWithoutAReferenceWhenOtherTextsOfTheWorkflowHoldItsName() {
		LoggedInUser owner = aMember();
		Made used = makeVariable(owner);
		Made notUsed = makeVariable(owner);
		ObjectNode workflow = (ObjectNode) GlobalVariableRequests.json(WorkflowFixture.withRequestBody("""
				[ "{#global.USED}", "{##global.OTHER}", "{global.OTHER}", "global.OTHER" ]
				""".replace("USED", used.name()).replace("OTHER", notUsed.name())));
		workflow.put("description", "{#global." + notUsed.name() + "}");
		((ObjectNode) workflow.at("/draft/nodes/request_1")).put("name", "{#global." + notUsed.name() + "}");
		String key = make(owner, workflow.toString());

		MvcTestResult deleteOfUsed = delete(owner, used);
		MvcTestResult deleteOfNotUsed = delete(owner, notUsed);

		GlobalVariableRequests.assertInUse(deleteOfUsed, Map.of(key, "Sync tickets"), 0);
		assertThat(deleteOfNotUsed).as("the delete of the global variable without a reference")
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	/** Without a look at the quoted texts, the 2 quoted texts of the second expression are 1 reference together. */
	@Test
	void deleteGivesNoContentOnlyForTheVariableInAQuotedTextWhenExpressionsHaveReferencesInAndOutsideQuotedTexts() {
		LoggedInUser owner = aMember();
		Made quoted = makeVariable(owner);
		Made outside = makeVariable(owner);
		Made between = makeVariable(owner);
		String key = make(owner, WorkflowFixture.withRequestBody("""
				[ { "$oc_expr": "'{#global.QUOTED}' == {#global.OUTSIDE}" },
				  { "$oc_expr": "'{#webhook.body.$[\\"' orElse {#global.BETWEEN} orElse '\\"]}'" } ]
				""".replace("QUOTED", quoted.name())
			.replace("OUTSIDE", outside.name())
			.replace("BETWEEN", between.name())));

		MvcTestResult deleteOfQuoted = delete(owner, quoted);
		MvcTestResult deleteOfOutside = delete(owner, outside);
		MvcTestResult deleteOfBetween = delete(owner, between);

		assertThat(deleteOfQuoted).as("the delete of the global variable in a quoted text")
			.hasStatus(HttpStatus.NO_CONTENT);
		GlobalVariableRequests.assertInUse(deleteOfOutside, Map.of(key, "Sync tickets"), 0);
		GlobalVariableRequests.assertInUse(deleteOfBetween, Map.of(key, "Sync tickets"), 0);
	}

	/**
	 * The make names 2 global variables, 1 of them 2 times. The full change keeps the second one and adds the third one,
	 * and the change of a part leaves no reference.
	 */
	@Test
	void eachSaveReplacesTheNamesInTheDocumentWhenItChangesTheReferencesOfTheNodes() {
		LoggedInUser owner = aMember();
		String first = makeVariable(owner).name();
		String second = makeVariable(owner).name();
		String third = makeVariable(owner).name();
		String key = make(owner, WorkflowFixture.withRequestBody("[ \"{#global." + first + "} to {#global." + second
				+ "}\", \"{#global." + first + "}\" ]"));

		String field = fieldWithTheNames(key, Set.of(first, second));
		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, WorkflowFixture
			.withRequestBody("[ \"{#global." + second + "}\", \"{#global." + third + "}\" ]"));
		String fieldAfterTheChange = fieldWithTheNames(key, Set.of(second, third));
		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, SECOND_ETAG, """
				[ { "op": "replace", "path": "/draft/nodes/request_1/request/body", "value": "No reference" } ]
				""");

		assertThat(change).as("the change of the full workflow").hasStatusOk();
		assertThat(fieldAfterTheChange).as("the field with the names after the change").isEqualTo(field);
		assertThat(patch).as("the change of a part").hasStatusOk();
		assertThat(StoredWorkflows.workflow(mongo, key).get(field)).as("the names after the change of a part")
			.isEqualTo(List.of());
	}

	@Test
	void deleteGivesNoContentForTheVariableWhenAChangeOrAPatchRemovesItsLastReference() {
		LoggedInUser owner = aMember();
		Made first = makeVariable(owner);
		Made second = makeVariable(owner);
		Made third = makeVariable(owner);
		String key = make(owner, workflowNaming("Sync tickets", first.name()));

		MvcTestResult firstBefore = delete(owner, first);
		assertThat(WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				workflowNaming("Sync tickets", second.name())))
			.as("the change of the full workflow").hasStatusOk();
		MvcTestResult firstAfter = delete(owner, first);
		MvcTestResult secondBefore = delete(owner, second);
		assertThat(WorkflowRequests.patch(mvc, owner.sessionJwt(), key, SECOND_ETAG, """
				[ { "op": "replace", "path": "/draft/nodes/request_1/request/body", "value": "{#global.NAME}" } ]
				""".replace("NAME", third.name()))).as("the change of a part").hasStatusOk();
		MvcTestResult secondAfter = delete(owner, second);
		MvcTestResult thirdAfter = delete(owner, third);

		Map<String, String> theWorkflow = Map.of(key, "Sync tickets");
		GlobalVariableRequests.assertInUse(firstBefore, theWorkflow, 0);
		assertThat(firstAfter).as("the delete after the full change").hasStatus(HttpStatus.NO_CONTENT);
		GlobalVariableRequests.assertInUse(secondBefore, theWorkflow, 0);
		assertThat(secondAfter).as("the delete after the change of a part").hasStatus(HttpStatus.NO_CONTENT);
		GlobalVariableRequests.assertInUse(thirdAfter, theWorkflow, 0);
	}

	/** The save sends the workflow as it is, so no node has a change. */
	@Test
	void deleteGivesInUseAfterOneNewSaveWhenTheDocumentOfTheWorkflowHasNoFieldWithTheNames() {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner);
		String workflow = workflowNaming("Sync tickets", variable.name());
		String key = make(owner, workflow);
		mongo.getCollection(StoredWorkflows.COLLECTION)
			.updateOne(new Document("_id", key),
					new Document("$unset", new Document(fieldWithTheNames(key, Set.of(variable.name())), "")));

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		MvcTestResult save = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, workflow);
		MvcTestResult delete = delete(owner, variable);

		assertThat(read).as("the read of the workflow without the field").hasStatusOk();
		assertThat(save).as("the new save").hasStatusOk();
		GlobalVariableRequests.assertInUse(delete, Map.of(key, "Sync tickets"), 0);
	}

	/** The self-host mode has only 1 tenant, so the test moves 1 of the 2 workflows to another tenant. */
	@Test
	void deleteCountsOnlyTheWorkflowsOfTheTenantWhenAWorkflowOfAnotherTenantNamesTheVariable() {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner);
		String here = make(owner, workflowNaming("Sync tickets", variable.name()));
		String there = make(owner, workflowNaming("Close tickets", variable.name()));
		StoredWorkflows.setField(mongo, there, TenantDocument.TENANT_ID, "another-tenant");

		MvcTestResult withBoth = delete(owner, variable);
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), here)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult withTheOther = delete(owner, variable);

		GlobalVariableRequests.assertInUse(withBoth, Map.of(here, "Sync tickets"), 0);
		assertThat(withTheOther).as("the delete without a workflow of the tenant").hasStatus(HttpStatus.NO_CONTENT);
	}

	/**
	 * The first workflow gets its reference while a global variable has the name in this form. The name then has other
	 * capital letters, so only the second workflow names the new global variable.
	 */
	@Test
	void deleteCountsOnlyTheWorkflowWithTheExactNameWhenAnotherWorkflowNamesItWithOtherCapitalLetters() {
		LoggedInUser owner = aMember();
		Made removed = makeVariable(owner);
		make(owner, workflowNaming("Sync tickets", removed.name()));
		StoredGlobalVariables.remove(mongo, removed.key());
		Made variable = makeVariable(owner, removed.name().toUpperCase(Locale.ROOT));
		String exact = make(owner, workflowNaming("Close tickets", variable.name()));

		MvcTestResult delete = delete(owner, variable);

		GlobalVariableRequests.assertInUse(delete, Map.of(exact, "Close tickets"), 0);
	}

	/** The owner of the global variable cannot read the workflow until the workflow is its own. */
	@Test
	void deleteStillGivesInUseWhenTheWorkflowMovesToANewOwner() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		Made variable = makeVariable(owner);
		assertThat(GlobalVariableRequests.share(mvc, owner.sessionJwt(), variable.key(),
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, ben), "execute")))
			.as("the share").hasStatusOk();
		String key = make(ben, workflowNaming("Sync tickets", variable.name()));

		MvcTestResult beforeTheMove = delete(owner, variable);
		assertThat(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), owner.userId()))
			.as("the delete of the owner of the workflow").hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult afterTheMove = delete(owner, variable);

		GlobalVariableRequests.assertInUse(beforeTheMove, Map.of(), 1);
		GlobalVariableRequests.assertInUse(afterTheMove, Map.of(key, "Sync tickets"), 0);
	}

	/** The test finds the index by its fields, so the name and the direction of the index are free. */
	@Test
	void startupCreatesAnIndexThatIsNotUniqueOnTheTenantAndTheNamesOfTheVariables() {
		LoggedInUser owner = aMember();
		String name = makeVariable(owner).name();
		String field = fieldWithTheNames(make(owner, workflowNaming("Sync tickets", name)), Set.of(name));

		List<IndexInfo> indexes = mongo.indexOps(StoredWorkflows.COLLECTION).getIndexInfo();

		assertThat(indexes).as("the indexes of the collection of the workflows")
			.filteredOn(index -> index.getIndexFields().stream().map(IndexField::getKey).toList()
				.equals(List.of(TenantDocument.TENANT_ID, field)))
			.singleElement()
			.satisfies(index -> assertThat(index.isUnique()).as("unique").isFalse());
	}

	/**
	 * The name of the only field in the document of the workflow whose value is a list with exactly these names, each 1
	 * time.
	 */
	private String fieldWithTheNames(String key, Set<String> names) {
		List<String> fields = StoredWorkflows.workflow(mongo, key)
			.entrySet()
			.stream()
			.filter(field -> field.getValue() instanceof Collection<?> values && values.size() == names.size()
					&& Set.copyOf(values).equals(names))
			.map(Map.Entry::getKey)
			.toList();
		assertThat(fields).as("the fields of the workflow document with the names of the global variables").hasSize(1);
		return fields.getFirst();
	}

	private MvcTestResult delete(LoggedInUser sender, Made variable) {
		return GlobalVariableRequests.delete(mvc, sender.sessionJwt(), variable.key());
	}

	private String make(LoggedInUser owner, String workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	/** A workflow with 1 node, a raw request whose body is a reference to the global variable. */
	private static String workflowNaming(String workflowName, String variable) {
		return WorkflowFixture.withRequestBody(workflowName, "\"{#global." + variable + "}\"");
	}

	private Made makeVariable(LoggedInUser owner) {
		return makeVariable(owner, GlobalVariableRequests.aName());
	}

	/** Makes a global variable with the value 5 and without a workflow limit. */
	private Made makeVariable(LoggedInUser owner, String name) {
		return new Made(name, GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "5").toString())));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** A global variable of a make: the name in a reference, and the key in the path of an endpoint. */
	private record Made(String name, String key) {

	}

}
