package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Core keeps the text of each correct expression of a workflow, character for character. A make, a change of the full
 * workflow and a change of some parts refuse a workflow with an incorrect expression: 400 and {@code invalid-workflow},
 * with the same error that the check endpoint gives. The error has the alias of the node, the JSON Pointer of the
 * expression, its code, the fixed message of the code, and in {@code position} the index of the incorrect character from
 * 0. Core keeps nothing of a refused workflow, and no response and no log line holds a part of the expression.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkflowExpressionIntegrationTest {

	private static final String INVALID_WORKFLOW = "invalid-workflow";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String CONDITION = "/draft/nodes/if_1/condition";

	/** An expression with only 1 equals sign, at the index 24. */
	private static final String ONE_EQUALS_SIGN = "{#webhook.body.$.limit} = 5";

	private static final String CORRECT = "{#webhook.body.$.limit} == 5";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowExpressionIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** The first make has 1 equals sign in the condition. The second make corrects it and changes no other part. */
	@Test
	void makeKeepsEachExpressionWithoutAChangeWhenTheOwnerCorrectsTheRefusedExpression() {
		LoggedInUser owner = aMember();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("if_1", ifWith("  !({#webhook.body.$.limit}\\t==5 )||\\n{#webhook.body.$.lead?} !empty "));
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#webhook.body.$.tickets[*]}\" }");
		nodes.put("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets/:id",
				  "request": { "path": { "id": { "$oc_expr": "{#webhook.body.$.id} orElse -1.50" } },
				    "query": { "open": { "$oc_expr": "{#webhook.body.$.state} != 'it\\\\'s closed'" } },
				    "header": { "X-Vip": { "$oc_expr": "{#webhook.body.$.tags} contains 'vip'" } },
				    "body": [ { "$oc_expr": "1 < 2 && 2 <= 2 && 3 > 2 && 3 >= 3" },
				      { "$oc_expr": "'srv-1' startsWith 'srv' && 'srv-1' endsWith '1' && 'srv-1' like 'SRV*'" },
				      { "$oc_expr": "'a' in {#webhook.body.$.tags} || {#webhook.body.$.id} exists" },
				      { "$oc_expr": "null orElse true != false" } ] } }
				""");
		ObjectNode correct = WorkflowFixture.withNodes(nodes);
		ObjectNode incorrect = correct.deepCopy();
		ObjectNode condition = (ObjectNode) incorrect.at("/draft/nodes/if_1");
		condition.put("condition", condition.get("condition").asString().replace("==", "="));

		MvcTestResult refused = WorkflowRequests.make(mvc, owner.sessionJwt(), incorrect.toString());
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), correct.toString());

		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), WorkflowRequests.keyOf(make));
		assertThat(read).as("the read").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read).get("draft")).as("the draft of the read")
			.isEqualTo(WorkflowRequests.fieldsOf(correct.toString()).get("draft"));
	}

	@Test
	void eachSaveGivesTheErrorOfTheCheckAndKeepsNothingWhenAnExpressionHasOneEqualsSign() {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), named("Sync tickets", CORRECT)));
		String incorrect = named("Sync more tickets", ONE_EQUALS_SIGN);

		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), incorrect);
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), incorrect);
		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, incorrect);
		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"[ { \"op\": \"replace\", \"path\": \"" + CONDITION + "\", \"value\": \"" + ONE_EQUALS_SIGN + "\" } ]");

		assertThat(check).as("the check").hasStatusOk();
		assertThat(errorsOf(check)).as("the errors of the check").singleElement()
			.satisfies(error -> assertThat(error)
				.containsOnlyKeys("alias", "path", "code", "message", "position")
				.containsEntry("alias", "if_1")
				.containsEntry("path", CONDITION)
				.containsEntry("code", "invalid-expression")
				.containsEntry("position", 24)
				.hasEntrySatisfying("message", message -> assertThat((String) message).isNotBlank()));
		for (MvcTestResult save : List.of(make, change, patch)) {
			LoginRequests.assertProblem(save, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
			assertThat(errorsOf(save)).as("the errors of a save").isEqualTo(errorsOf(check));
		}
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read.getResponse().getHeader(HttpHeaders.ETAG)).as("the ETag of the read").isEqualTo(FIRST_ETAG);
		assertThat(read).bodyJson().extractingPath("$.name").isEqualTo("Sync tickets");
		assertThat(read).bodyJson().extractingPath("$.draft.nodes.if_1.condition").isEqualTo(CORRECT);
		assertThat(workflowsOf(owner)).as("the workflows of the owner").isEqualTo(1);
	}

	@Test
	void makeKeepsAnExpressionOf10000CharactersAndRefusesItWhenItHasOneMore() {
		LoggedInUser owner = aMember();
		String longest = "'" + "a".repeat(9_998) + "'";

		MvcTestResult kept = WorkflowRequests.make(mvc, owner.sessionJwt(), named("Longest", longest));
		MvcTestResult refused = WorkflowRequests.make(mvc, owner.sessionJwt(), named("Too long", longest + " "));

		WorkflowRequests.keyOf(kept);
		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(errorsOf(refused))
			.extracting(error -> error.get("path"), error -> error.get("code"), error -> error.get("position"))
			.containsExactly(tuple(CONDITION, "expression-outside-limits", 0));
		assertThat(workflowsOf(owner)).as("the workflows of the owner").isEqualTo(1);
	}

	/** The marker is in a quoted text before and after the error, in a reference, in a word, and in a text without an end. */
	@Test
	void makeShowsNoPartOfTheExpressionInTheResponseAndInTheLogWhenTheExpressionIsIncorrect(CapturedOutput output) {
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		String workflow = WorkflowFixture.withRequestBody("""
				[ { "$oc_expr": "1 = 'MARKER'" }, { "$oc_expr": "'MARKER' = 1" }, { "$oc_expr": "'MARKER" },
				  { "$oc_expr": "{#webhook.body.$.MARKER} = 1" }, { "$oc_expr": "1 == MARKER" } ]
				""".replace("MARKER", marker));

		MvcTestResult make = WorkflowRequests.make(mvc, aMember().sessionJwt(), workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(errorsOf(make)).as("the errors").hasSize(5)
			.allSatisfy(error -> assertThat(error).containsEntry("code", "invalid-expression"));
		assertThat(make).bodyText().doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private long workflowsOf(LoggedInUser owner) {
		return mongo.getCollection(StoredWorkflows.COLLECTION)
			.countDocuments(new Document("owner", owner.userId()));
	}

	/** A workflow with the name and with 1 IF, whose condition is the expression. */
	private static String named(String name, String condition) {
		return WorkflowFixture.withNode("if_1", ifWith(condition)).put("name", name).toString();
	}

	private static String ifWith(String condition) {
		return "{ \"type\": \"if\", \"condition\": \"" + condition + "\" }";
	}

	private static List<Map<String, Object>> errorsOf(MvcTestResult response) {
		return JsonPath.read(LoginRequests.bodyOf(response), "$.errors");
	}

}
