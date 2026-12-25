package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.HashCodes;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A placeholder in an expression of a workflow names a public item of the connector of its node. A protected item, a
 * private item and an unknown name give the same response: the status code 400, {@code invalid-workflow} and the error
 * {@code placeholder-not-usable} with the {@code position} of the placeholder. A condition gives the same error for each
 * name, because an IF has no connector. Core keeps nothing of a refused workflow.
 * <p>
 * The sender needs {@code execute} on the connector and no access level on its invoker. Without {@code execute}, the node
 * has only the error of its connector. When an item is no public item any more, a node without a change gives a warning,
 * in a save, in a check and in a read. No response and no log line holds a part of the expression.
 * <p>
 * The connector of the tests has the public items {@code url} and {@code team}, the protected items {@code apiKey} and
 * {@code $secret}, and the private item {@code authorization}. It has no value for {@code team} and {@code $secret}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkflowPlaceholderIntegrationTest {

	private static final String INVALID_WORKFLOW = "invalid-workflow";

	private static final String NOT_USABLE = "placeholder-not-usable";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String NODE = "/draft/nodes/getTickets_1";

	private static final String EXPRESSION = NODE + "/request/header/X-Team/$oc_expr";

	/** Much more than a check with 5 MB of placeholders needs, and less than one whose time grows with the square. */
	private static final int TIME_LIMIT_SECONDS = 10;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowPlaceholderIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** The placeholder before the incorrect one names a public item without a value, which a save does not examine. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "apiKey", "$secret", "authorization", "no-such.item" })
	void eachSaveGivesTheErrorOfTheCheckAndKeepsNothingWhenAnExpressionNamesNoPublicItem(String item) {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String key = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), named("Sync tickets", connector, "{team}")));
		String incorrect = named("Sync more tickets", connector, "{team} orElse {" + item + "}");

		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), incorrect);
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), incorrect);
		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, incorrect);
		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"[ { \"op\": \"replace\", \"path\": \"" + EXPRESSION + "\", \"value\": \"{team} orElse {" + item
						+ "}\" } ]");

		assertThat(check).as("the check").hasStatusOk();
		assertThat(errorsOf(check)).as("the errors of the check").singleElement()
			.satisfies(error -> assertThat(error)
				.containsOnlyKeys("alias", "path", "code", "message", "position")
				.containsEntry("alias", "getTickets_1")
				.containsEntry("path", EXPRESSION)
				.containsEntry("code", NOT_USABLE)
				.containsEntry("position", 14)
				.hasEntrySatisfying("message",
						message -> assertThat((String) message).isNotBlank().doesNotContain(item)));
		for (MvcTestResult save : List.of(make, change, patch)) {
			LoginRequests.assertProblem(save, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
			assertThat(errorsOf(save)).as("the errors of a save").isEqualTo(errorsOf(check));
		}
		assertThat(LoginRequests.bodyOf(check)).as("the body of the check").isEqualTo(LoginRequests.bodyOf(WorkflowRequests
			.check(mvc, owner.sessionJwt(), named("Sync more tickets", connector, "{team} orElse {unknown}"))));
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read.getResponse().getHeader(HttpHeaders.ETAG)).as("the ETag of the read").isEqualTo(FIRST_ETAG);
		assertThat(expressionOf(read)).as("the stored expression").isEqualTo("{team}");
		assertThat(workflowsOf(owner)).as("the workflows of the owner").isEqualTo(1);
	}

	/** The item is public in the connector of the operation, but the IF has no connector. */
	@Test
	void makeGivesTheErrorOfAProtectedItemAtTheConditionAndKeepsTheWorkflowWhenOnlyTheOperationHasThePlaceholder() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation(connector, "{url}"));
		nodes.put("if_1", ifWith("{url} == 'a'"));
		String refused = WorkflowFixture.withNodes(nodes).toString();
		nodes.put("if_1", ifWith("{#getTickets_1.rs.status} == 200"));
		String correct = WorkflowFixture.withNodes(nodes).toString();

		MvcTestResult refusedMake = WorkflowRequests.make(mvc, owner.sessionJwt(), refused);
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), correct);

		LoginRequests.assertProblem(refusedMake, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		Map<String, Object> errorOfAProtectedItem = errorsOf(
				WorkflowRequests.check(mvc, owner.sessionJwt(), named("Sync tickets", connector, "{apiKey}")))
			.getFirst();
		assertThat(errorsOf(refusedMake)).as("the errors").containsExactly(Map.of("alias", "if_1", "path",
				"/draft/nodes/if_1/condition", "code", NOT_USABLE, "message", errorOfAProtectedItem.get("message"),
				"position", 0));
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), WorkflowRequests.keyOf(make));
		assertThat(expressionOf(read)).as("the stored expression").isEqualTo("{url}");
	}

	/**
	 * With {@code view} the response is the same for a public and for a protected item, so it does not show which item is
	 * public. With {@code execute}, the sender still has no access level on the invoker.
	 */
	@Test
	void makeExaminesThePlaceholderWithExecuteAndWithoutAnAccessLevelOnTheInvokerAndNotWithView() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		assertThat(InvokerRequests.read(mvc, sender.sessionJwt(), invokerOf(owner, connector)))
			.as("the read of the invoker")
			.hasStatus(HttpStatus.NOT_FOUND);
		String withAPublicItem = named("Sync tickets", connector, "{url}");
		String withAProtectedItem = named("Sync tickets", connector, "{apiKey}");

		share(owner, connector, sender, "view");
		MvcTestResult publicWithView = WorkflowRequests.make(mvc, sender.sessionJwt(), withAPublicItem);
		MvcTestResult protectedWithView = WorkflowRequests.make(mvc, sender.sessionJwt(), withAProtectedItem);
		share(owner, connector, sender, "execute");
		MvcTestResult protectedWithExecute = WorkflowRequests.make(mvc, sender.sessionJwt(), withAProtectedItem);
		MvcTestResult publicWithExecute = WorkflowRequests.make(mvc, sender.sessionJwt(), withAPublicItem);

		LoginRequests.assertProblem(protectedWithView, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(errorsOf(protectedWithView)).as("the errors with view").singleElement()
			.satisfies(error -> assertThat(error).containsEntry("path", NODE + "/connector")
				.containsEntry("code", "connector-not-usable"));
		assertThat(LoginRequests.bodyOf(publicWithView)).as("the body for a public item with view")
			.isEqualTo(LoginRequests.bodyOf(protectedWithView));
		LoginRequests.assertProblem(protectedWithExecute, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(errorsOf(protectedWithExecute)).as("the errors with execute").singleElement()
			.satisfies(error -> assertThat(error).containsEntry("path", EXPRESSION)
				.containsEntry("code", NOT_USABLE)
				.containsEntry("position", 0));
		WorkflowRequests.keyOf(publicWithExecute);
		assertThat(warningsOf(publicWithExecute)).as("the warnings for a public item with execute").isEmpty();
	}

	/**
	 * The item {@code team} is public at the make, and protected after it. The first change has only a new workflow name,
	 * and the second one also changes the node.
	 */
	@Test
	void changeKeepsTheWorkflowWithAWarningOnlyWhenTheNodeHasNoChangeAndTheItemIsNoPublicItemAnyMore() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String key = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), named("Sync tickets", connector, "'a' == {team}")));
		protectTheItemTeam(owner, invokerOf(owner, connector));
		ObjectNode renamed = InvokerChanges.jsonOf(named("Sync orders", connector, "'a' == {team}"));
		ObjectNode changed = renamed.deepCopy();
		((ObjectNode) changed.at(NODE)).put("method", "POST");

		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(),
				renamed.deepCopy().put("key", key).toString());
		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, renamed.toString());
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		MvcTestResult refused = WorkflowRequests.change(mvc, owner.sessionJwt(), key, "\"2\"", changed.toString());

		assertThat(change).as("the change of the workflow name").hasStatusOk();
		assertThat(warningsOf(change)).as("the warnings of the change").singleElement()
			.satisfies(warning -> assertThat(warning)
				.containsOnlyKeys("alias", "path", "code", "message", "position")
				.containsEntry("alias", "getTickets_1")
				.containsEntry("path", EXPRESSION)
				.containsEntry("code", NOT_USABLE)
				.containsEntry("position", 7));
		assertThat(check).as("the check").hasStatusOk();
		assertThat(errorsOf(check)).as("the errors of the check").isEmpty();
		assertThat(warningsOf(check)).as("the warnings of the check").isEqualTo(warningsOf(change));
		assertThat(read).bodyJson().extractingPath("$.name").isEqualTo("Sync orders");
		assertThat(warningsOf(read)).as("the warnings of the read").isEqualTo(warningsOf(change));
		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(errorsOf(refused)).as("the errors of the change of the node").isEqualTo(warningsOf(change));
	}

	/** The marker is in the name of the placeholder, in a quoted text and in a reference, in 2 nodes. */
	@Test
	void makeAndCheckShowNoPartOfTheExpressionInTheResponseAndInTheLogWhenThePlaceholderNamesNoPublicItem(
			CapturedOutput output) {
		LoggedInUser sender = aMember();
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		String expression = "'MARKER' == {MARKER} || {#webhook.body.$.MARKER} exists".replace("MARKER", marker);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation(ConnectorRequests.makeWithANewInvoker(mvc, sender), expression));
		nodes.put("if_1", ifWith(expression));
		String workflow = WorkflowFixture.withNodes(nodes).toString();

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);
		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(errorsOf(make)).as("the errors").hasSize(2)
			.allSatisfy(error -> assertThat(error).containsEntry("code", NOT_USABLE));
		assertThat(make).bodyText().doesNotContain(marker);
		assertThat(check).bodyText().doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/**
	 * An HTTP client can choose the names so that all of them have 1 hash code. The time for 100,000 of them must not grow
	 * with the square of their number, because then 1 request keeps core busy for a long time.
	 */
	@Test
	@Timeout(value = TIME_LIMIT_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void checkGivesTheErrorsInAShortTimeWhen100000UnknownNamesHaveOneHashCode() {
		LoggedInUser sender = aMember();
		ObjectNode workflow = InvokerChanges
			.jsonOf(named("Sync tickets", ConnectorRequests.makeWithANewInvoker(mvc, sender), "{url}"));
		ArrayNode body = ((ObjectNode) workflow.at(NODE + "/request")).putArray("body");
		List<String> names = HashCodes.textsWithOneHashCode(100_000).toList();
		for (int first = 0; first < names.size(); first += 200) {
			body.addObject().put("$oc_expr", names.subList(first, first + 200)
				.stream()
				.map(name -> "{" + name + "}")
				.collect(Collectors.joining(",", "[", "]")));
		}

		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow.toString());

		assertThat(check).as("the check").hasStatusOk();
		assertThat(errorsOf(check)).as("the errors").hasSize(100)
			.allSatisfy(error -> assertThat(error).containsEntry("code", NOT_USABLE).containsEntry("position", 1));
	}

	/** A workflow with the name and with 1 connector operation, which has the expression in a header. */
	private static String named(String name, String connector, String expression) {
		return WorkflowFixture.withNode("getTickets_1", operation(connector, expression)).put("name", name).toString();
	}

	private static String operation(String connector, String expression) {
		return """
				{ "type": "operation", "connector": "KEY", "method": "GET", "url": "{url}/tickets",
				  "request": { "header": { "X-Team": { "$oc_expr": "TEXT" } } } }
				""".replace("KEY", connector).replace("TEXT", expression);
	}

	private static String ifWith(String condition) {
		return "{ \"type\": \"if\", \"condition\": \"" + condition + "\" }";
	}

	/** Makes the public item {@code team} of the invoker a protected item, which each connector of it then has too. */
	private void protectTheItemTeam(LoggedInUser owner, String invoker) {
		InvokerChanges.Read before = InvokerChanges.read(mvc, owner, invoker);
		ObjectNode changed = InvokerChanges.jsonOf(before.body());
		for (JsonNode item : changed.get("config")) {
			if (item.path("name").asString().equals("team")) {
				((ObjectNode) item).put("access", "protected");
			}
		}
		assertThat(InvokerRequests.change(mvc, owner.sessionJwt(), invoker, before.etag(), changed.toString()))
			.as("the change of the invoker")
			.hasStatusOk();
		assertThat(LoginRequests.bodyOf(InvokerRequests.read(mvc, owner.sessionJwt(), invoker)))
			.as("the changed invoker")
			.isNotEqualTo(before.body());
	}

	/** The invoker key of the connector, as its owner reads it. */
	private String invokerOf(LoggedInUser owner, String connector) {
		return JsonPath.read(LoginRequests.bodyOf(ConnectorRequests.read(mvc, owner.sessionJwt(), connector)),
				"$.invoker");
	}

	private void share(LoggedInUser owner, String connector, LoggedInUser user, String level) {
		assertThat(ConnectorRequests.share(mvc, owner.sessionJwt(), connector,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level)))
			.as("the share with the access level %s", level).hasStatusOk();
	}

	private static String expressionOf(MvcTestResult read) {
		return JsonPath.read(LoginRequests.bodyOf(read),
				"$.draft.nodes.getTickets_1.request.header['X-Team']['$oc_expr']");
	}

	private static List<Map<String, Object>> errorsOf(MvcTestResult response) {
		assertThat(response).bodyJson().extractingPath("$.errors").asArray();
		return JsonPath.read(LoginRequests.bodyOf(response), "$.errors");
	}

	private static List<Map<String, Object>> warningsOf(MvcTestResult response) {
		assertThat(response).bodyJson().extractingPath("$.warnings").asArray();
		return JsonPath.read(LoginRequests.bodyOf(response), "$.warnings");
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private long workflowsOf(LoggedInUser owner) {
		return mongo.getCollection(StoredWorkflows.COLLECTION).countDocuments(new Document("owner", owner.userId()));
	}

}
