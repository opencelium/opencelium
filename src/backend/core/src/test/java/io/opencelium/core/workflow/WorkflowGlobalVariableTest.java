package io.opencelium.core.workflow;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.assertj.core.groups.Tuple;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerRequests;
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
 * The global variables in the nodes of a workflow. A make and a change need the access level {@code execute} of the
 * sender on each global variable that a new or changed node names. An unknown name and a global variable without
 * {@code execute} give the same response: the status code 400, {@code invalid-workflow} and the error
 * {@code global-variable-not-usable} at the text with the reference. Core keeps nothing. A name is case-sensitive. The
 * check endpoint gives the same errors and warnings with the status code 200.
 * <p>
 * Core keeps the workflow with a warning when a node without a change names such a global variable, and when a path finds
 * nothing in the value: {@code global-variable-path-empty}. A read gives these warnings for the OpenCelium user who
 * reads and at the time of the read. A reference to a secret global variable is an error at each place of a node.
 * <p>
 * No response and no log line shows the value of a global variable or a text of a node.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkflowGlobalVariableTest {

	private static final String NOT_USABLE = "global-variable-not-usable";

	private static final String PATH_EMPTY = "global-variable-path-empty";

	private static final String INVALID_WORKFLOW = "invalid-workflow";

	/** The header {@code ETag} of a new workflow. */
	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	/** Much more than a check with 5 MB of references needs, and less than it needs when its time grows with the square. */
	private static final int TIME_LIMIT_SECONDS = 10;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowGlobalVariableTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** The first text names a global variable of the sender, so only the second text has an error. */
	@Test
	void makeAndCheckGiveTheErrorAtTheTextAndKeepNothingWhenAGlobalVariableIsUnknown() {
		LoggedInUser sender = aMember();
		String known = makeVariable(sender, "5").name();
		String unknown = GlobalVariableRequests.aName();
		String workflow = WorkflowFixture.withRequestBody(
				"[ \"{#global." + known + "}\", \"At most {#global." + unknown + "} items\" ]");

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);
		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(errorsOf(make)).singleElement().satisfies(error -> {
			assertThat(error).containsOnlyKeys("alias", "path", "code", "message")
				.containsEntry("alias", "request_1")
				.containsEntry("path", "/draft/nodes/request_1/request/body/1")
				.containsEntry("code", NOT_USABLE);
			assertThat((String) error.get("message")).isNotBlank().doesNotContain(unknown);
		});
		assertThat(warningsOf(make)).isEmpty();
		assertThat(check).as("the check").hasStatusOk();
		assertThat(errorsOf(check)).as("the errors of the check").isEqualTo(errorsOf(make));
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	/** The name is in use in each of these forms, but a reference must have the exact form. */
	@Test
	void makeGivesTheErrorOfAnUnknownGlobalVariableWhenOnlyTheCapitalLettersOfTheNameDiffer() {
		LoggedInUser sender = aMember();
		String name = makeVariable(sender, "5").name();

		MvcTestResult lowerCase = WorkflowRequests.make(mvc, sender.sessionJwt(),
				workflowWith(name.toLowerCase(Locale.ROOT)));
		MvcTestResult exact = WorkflowRequests.make(mvc, sender.sessionJwt(), workflowWith(name));

		LoginRequests.assertProblem(lowerCase, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(errorsOf(lowerCase))).containsExactly(notUsable("request_1"));
		WorkflowRequests.keyOf(exact);
		assertThat(warningsOf(exact)).as("the warnings with the exact name").isEmpty();
	}

	/**
	 * The response is the response for an unknown name in each byte, so it does not show that another OpenCelium user has
	 * a global variable with this name, that it is secret, or that the path finds nothing in its value.
	 */
	@ParameterizedTest(name = "{0}, secret: {1}")
	@CsvSource({ "none, false", "view, false", "none, true", "view, true" })
	void makeAndCheckGiveTheResponseOfAnUnknownGlobalVariableWhenTheAccessLevelIsBelowExecute(String level,
			boolean secret) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		Made variable = secret ? makeSecret(owner) : makeVariable(owner, "{ \"max\": 5 }");
		share(owner, variable, sender, level);
		String workflow = workflowWith(variable.name() + ".$.min");
		String unknown = workflowWith(GlobalVariableRequests.aName() + ".$.min");

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);
		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(errorsOf(make))).containsExactly(notUsable("request_1"));
		assertThat(LoginRequests.bodyOf(make)).as("the body of the make")
			.isEqualTo(LoginRequests.bodyOf(WorkflowRequests.make(mvc, sender.sessionJwt(), unknown)));
		assertThat(check).as("the check").hasStatusOk();
		assertThat(LoginRequests.bodyOf(check)).as("the body of the check")
			.isEqualTo(LoginRequests.bodyOf(WorkflowRequests.check(mvc, sender.sessionJwt(), unknown)));
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
	}

	@Test
	void makeKeepsTheWorkflowWithoutAWarningWhenTheAccessLevelOfTheSenderBecomesExecute() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		Made variable = makeVariable(owner, "{ \"max\": 5 }");
		String workflow = workflowWith(variable.name() + ".$.max");

		share(owner, variable, sender, "view");
		MvcTestResult makeWithView = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);
		share(owner, variable, sender, "execute");
		MvcTestResult makeWithExecute = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);

		assertThat(makeWithView).as("the make with view").hasStatus(HttpStatus.BAD_REQUEST);
		String key = WorkflowRequests.keyOf(makeWithExecute);
		assertThat(warningsOf(makeWithExecute)).as("the warnings with execute").isEmpty();
		MvcTestResult read = WorkflowRequests.read(mvc, sender.sessionJwt(), key);
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read of the sender")
			.containsEntry("draft", WorkflowRequests.fieldsOf(workflow).get("draft"))
			.containsEntry("warnings", List.of());
	}

	/**
	 * The sender loses the access level after the make. The first change gives {@code createCI_1} only a new name, and
	 * {@code sendReport_1} a new URL, so only the second node has a change.
	 */
	@Test
	void changeGivesAWarningForANodeWithoutAChangeAndAnErrorForAChangedNodeWhenTheAccessLevelIsRemoved() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		Made variable = makeVariable(owner, "5");
		share(owner, variable, sender, "execute");
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("createCI_1", request(variable.name()));
		nodes.put("sendReport_1", request(variable.name()));
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sender.sessionJwt(),
				WorkflowFixture.withNodes(nodes).toString()));
		share(owner, variable, sender, "none");
		ObjectNode renamed = WorkflowFixture.withNodes(nodes);
		((ObjectNode) renamed.at("/draft/nodes/createCI_1")).put("name", "Make a CI");
		ObjectNode changed = renamed.deepCopy();
		((ObjectNode) changed.at("/draft/nodes/sendReport_1")).put("url", "https://api.example.com/reports");

		MvcTestResult refused = WorkflowRequests.change(mvc, sender.sessionJwt(), key, FIRST_ETAG, changed.toString());
		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(),
				changed.deepCopy().put("key", key).toString());
		MvcTestResult kept = WorkflowRequests.change(mvc, sender.sessionJwt(), key, FIRST_ETAG, renamed.toString());

		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(errorsOf(refused))).as("the errors of the refused change")
			.containsExactly(notUsable("sendReport_1"));
		assertThat(findings(warningsOf(refused))).as("the warnings of the refused change")
			.containsExactly(notUsable("createCI_1"));
		assertThat(check).as("the check").hasStatusOk();
		assertThat(errorsOf(check)).as("the errors of the check").isEqualTo(errorsOf(refused));
		assertThat(warningsOf(check)).as("the warnings of the check").isEqualTo(warningsOf(refused));
		assertThat(kept).as("the change without a changed node").hasStatusOk();
		assertThat(kept.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly(SECOND_ETAG);
		assertThat(findings(warningsOf(kept))).as("the warnings of the change without a changed node")
			.containsExactlyInAnyOrder(notUsable("createCI_1"), notUsable("sendReport_1"));
	}

	/**
	 * The texts 2 and 3 have a path that finds nothing. The paths of the texts 4 to 6 can name more than 1 place, and the
	 * path of the text 7 has an index, so core does not examine them.
	 */
	@Test
	void makeAndCheckGiveAWarningOnlyAtTheTextWithAPathToOnePlaceWhenThePathFindsNothing() {
		LoggedInUser sender = aMember();
		String name = makeVariable(sender, "{ \"max\": 5, \"teams\": [ { \"id\": 1 } ] }").name();
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "closeTicket_1", """
				[ "{#global.NAME}", "{#global.NAME.$.max} of {#global.NAME.$.teams[0].id}", "{#global.NAME.$.min}",
				  "{#global.NAME.$.teams[0].id} of {#global.NAME.$.teams[7].id}", "{#global.NAME.$.teams[*].name}",
				  "{#global.NAME.$..name}", "{#global.NAME.$.teams[?(@.id == 9)]}",
				  "{#global.NAME.$.teams[{#loop_1.index}].name}" ]
				""".replace("NAME", name));

		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow.toString());
		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow.toString());

		WorkflowRequests.keyOf(make);
		assertThat(findings(warningsOf(make))).as("the warnings of the make").containsExactly(
				tuple("closeTicket_1", "/draft/nodes/closeTicket_1/request/body/2", PATH_EMPTY),
				tuple("closeTicket_1", "/draft/nodes/closeTicket_1/request/body/3", PATH_EMPTY));
		assertThat(check).as("the check").hasStatusOk();
		assertThat(errorsOf(check)).as("the errors of the check").isEmpty();
		assertThat(warningsOf(check)).as("the warnings of the check").isEqualTo(warningsOf(make));
	}

	/** The tenant admin can use each global variable of the tenant, so its read has no warning. */
	@Test
	void readGivesAWarningOnlyWhileTheAccessLevelOfTheReaderIsBelowExecute() {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		Made variable = makeVariable(owner, "5");
		share(owner, variable, reader, "execute");
		String key = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, reader.sessionJwt(), workflowWith(variable.name())));

		share(owner, variable, reader, "none");
		MvcTestResult readWithNone = WorkflowRequests.read(mvc, reader.sessionJwt(), key);
		MvcTestResult readOfTheAdmin = WorkflowRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);
		share(owner, variable, reader, "execute");
		MvcTestResult readWithExecute = WorkflowRequests.read(mvc, reader.sessionJwt(), key);

		assertThat(readWithNone).as("the read with none").hasStatusOk();
		assertThat(findings(warningsOf(readWithNone))).as("the warnings with none")
			.containsExactly(notUsable("request_1"));
		assertThat(readOfTheAdmin).as("the read of the tenant admin").hasStatusOk();
		assertThat(warningsOf(readOfTheAdmin)).as("the warnings of the tenant admin").isEmpty();
		assertThat(readWithExecute).as("the read with execute").hasStatusOk();
		assertThat(warningsOf(readWithExecute)).as("the warnings with execute").isEmpty();
	}

	@Test
	void readGivesAWarningWhenAChangeOfTheValueRemovesThePlaceOfThePath() {
		LoggedInUser owner = aMember();
		Made variable = makeVariable(owner, "{ \"max\": 5 }");
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), workflowWith(variable.name() + ".$.max"));
		assertThat(warningsOf(make)).as("the warnings before the change of the value").isEmpty();
		assertThat(GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), FIRST_ETAG,
				"{ \"value\": { \"min\": 1 } }"))
			.as("the change of the value").hasStatusOk();

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), WorkflowRequests.keyOf(make));

		assertThat(read).hasStatusOk();
		assertThat(findings(warningsOf(read)))
			.containsExactly(tuple("request_1", "/draft/nodes/request_1/request/body", PATH_EMPTY));
	}

	/** The sender owns the secret global variable, so only the place of the reference is incorrect. */
	@Test
	void makeAndCheckGiveAnErrorWhenTheBodyOfARequestNamesASecretGlobalVariable() {
		LoggedInUser owner = aMember();
		String workflow = workflowWith(makeSecret(owner).name());

		assertThat(refusalAt("/draft/nodes/request_1/request/body", owner, workflow)).containsEntry("code",
				"secret-not-in-header");
	}

	/** The secret has the address of the node, but core confirms no address of a node yet, so it refuses this one too. */
	@Test
	void makeAndCheckGiveAnErrorWhenTheHeaderOfARequestNamesASecretGlobalVariable() {
		LoggedInUser owner = aMember();
		String workflow = WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://chat.example.com/messages",
				  "request": { "header": { "Authorization": "Bearer {#global.NAME}" } } }
				""".replace("NAME", makeSecret(owner).name())).toString();

		assertThat(refusalAt("/draft/nodes/request_1/request/header/Authorization", owner, workflow))
			.containsEntry("code", "secret-address-refused");
	}

	/** The texts have an unknown name, a path that finds nothing next to a value, and a secret global variable. */
	@Test
	void makeAndCheckShowNoNameAndNoValueInTheResponseAndInTheLogWhenEachReferenceGetsAnErrorOrAWarning(
			CapturedOutput output) {
		LoggedInUser owner = aMember();
		String unknown = "Unknown" + randomText();
		String value = "Value" + randomText();
		String secret = "Secret" + randomText();
		String name = makeVariable(owner, "{ \"max\": \"" + value + "\" }").name();
		String secretName = makeSecret(owner, secret).name();
		String workflow = WorkflowFixture.withRequestBody("""
				[ "{#global.UNKNOWN}", "{#global.NAME.$.min} of {#global.NAME.$.max}", "{#global.SECRET}" ]
				""".replace("UNKNOWN", unknown).replace("NAME", name).replace("SECRET", secretName));

		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), workflow);
		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(errorsOf(make)).as("the errors").hasSize(2);
		assertThat(warningsOf(make)).as("the warnings").hasSize(1);
		assertThat(make).bodyText().doesNotContain(unknown, name, secretName, value, secret);
		assertThat(check).bodyText().doesNotContain(unknown, name, secretName, value, secret);
		assertThat(output.getAll()).as("the log").doesNotContain(unknown, name, secretName, value, secret);
	}

	/**
	 * An HTTP client can choose the names so that all of them have 1 hash code. The time for 100,000 of them must not grow
	 * with the square of their number, because then 1 request keeps core busy for a long time.
	 */
	@Test
	@Timeout(value = TIME_LIMIT_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void checkGivesTheErrorInAShortTimeWhen100000UnknownNamesHaveOneHashCode() {
		LoggedInUser sender = aMember();
		String references = textsWithOneHashCode(100_000).map(name -> "{#global." + name + "}")
			.collect(Collectors.joining());

		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(),
				WorkflowFixture.withRequestBody("\"" + references + "\""));

		assertThat(check).hasStatusOk();
		assertThat(findings(errorsOf(check))).containsExactly(notUsable("request_1"));
	}

	/** The paths of 1 name can have 1 hash code too, and here each path finds nothing in the value. */
	@Test
	@Timeout(value = TIME_LIMIT_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void checkGivesTheWarningInAShortTimeWhen60000PathsHaveOneHashCode() {
		LoggedInUser sender = aMember();
		String name = makeVariable(sender, "{ \"max\": 5 }").name();
		String references = textsWithOneHashCode(60_000).map(key -> "{#global." + name + ".$." + key + "}")
			.collect(Collectors.joining());

		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(),
				WorkflowFixture.withRequestBody("\"" + references + "\""));

		assertThat(check).hasStatusOk();
		assertThat(errorsOf(check)).as("the errors").isEmpty();
		assertThat(findings(warningsOf(check)))
			.containsExactly(tuple("request_1", "/draft/nodes/request_1/request/body", PATH_EMPTY));
	}

	/**
	 * Core must refuse the make with 1 error at the JSON Pointer, give the same error in a check, and keep nothing.
	 *
	 * @return the fields of the error
	 */
	private Map<String, Object> refusalAt(String path, LoggedInUser sender, String workflow) {
		MvcTestResult make = WorkflowRequests.make(mvc, sender.sessionJwt(), workflow);
		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(errorsOf(make)).singleElement().satisfies(error -> {
			assertThat(error).containsEntry("alias", "request_1").containsEntry("path", path);
			assertThat((String) error.get("message")).isNotBlank();
		});
		assertThat(check).as("the check").hasStatusOk();
		assertThat(errorsOf(check)).as("the errors of the check").isEqualTo(errorsOf(make));
		assertThat(workflowsOf(sender)).as("the workflows of the sender").isZero();
		return errorsOf(make).getFirst();
	}

	/**
	 * A correct workflow with 1 node, the raw request {@code request_1}, whose body is the reference.
	 *
	 * @param reference the name of the global variable, and its path as an option
	 */
	private static String workflowWith(String reference) {
		return WorkflowFixture.withRequestBody("\"{#global." + reference + "}\"");
	}

	/** A raw request whose body names the global variable. */
	private static String request(String name) {
		return """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": "{#global.NAME}" } }
				""".replace("NAME", name);
	}

	/** The error or the warning of the body of the node, which names a global variable that is not usable. */
	private static Tuple notUsable(String alias) {
		return tuple(alias, "/draft/nodes/" + alias + "/request/body", NOT_USABLE);
	}

	/** @param value the JSON text of the value */
	private Made makeVariable(LoggedInUser owner, String value) {
		String name = GlobalVariableRequests.aName();
		return new Made(name, GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, value).toString())));
	}

	private Made makeSecret(LoggedInUser owner) {
		return makeSecret(owner, randomText());
	}

	private Made makeSecret(LoggedInUser owner, String value) {
		String name = GlobalVariableRequests.aName();
		return new Made(name, GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.secretBody(name, value, "https://chat.example.com").toString())));
	}

	/**
	 * Different texts of 34 letters with 1 hash code: {@code Aa} and {@code BB} have the same one, so each sequence of
	 * them has it too.
	 */
	private static Stream<String> textsWithOneHashCode(int count) {
		return IntStream.range(0, count)
			.mapToObj(number -> IntStream.range(0, 17)
				.mapToObj(bit -> (number >> bit & 1) == 0 ? "Aa" : "BB")
				.collect(Collectors.joining()));
	}

	/** A text that no other text of a test holds. */
	private static String randomText() {
		return UUID.randomUUID().toString().replace("-", "");
	}

	/** @param level the new access level of the user on the global variable; {@code none} removes the ACL entry */
	private void share(LoggedInUser owner, Made variable, LoggedInUser user, String level) {
		assertThat(GlobalVariableRequests.share(mvc, owner.sessionJwt(), variable.key(),
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level)))
			.as("the share with the access level %s", level).hasStatusOk();
	}

	private static List<Map<String, Object>> errorsOf(MvcTestResult response) {
		assertThat(response).bodyJson().extractingPath("$.errors").asArray();
		return JsonPath.read(LoginRequests.bodyOf(response), "$.errors");
	}

	private static List<Map<String, Object>> warningsOf(MvcTestResult response) {
		assertThat(response).bodyJson().extractingPath("$.warnings").asArray();
		return JsonPath.read(LoginRequests.bodyOf(response), "$.warnings");
	}

	/** Each error or each warning without its message: the alias, the JSON Pointer and the code. */
	private static List<Tuple> findings(List<Map<String, Object>> findings) {
		return findings.stream()
			.map(finding -> tuple(finding.get("alias"), finding.get("path"), finding.get("code")))
			.toList();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private long workflowsOf(LoggedInUser owner) {
		return mongo.getCollection(StoredWorkflows.COLLECTION).countDocuments(new Document("owner", owner.userId()));
	}

	/** A global variable of a make: the name in a reference, and the key in the path of an endpoint. */
	private record Made(String name, String key) {

	}

}
