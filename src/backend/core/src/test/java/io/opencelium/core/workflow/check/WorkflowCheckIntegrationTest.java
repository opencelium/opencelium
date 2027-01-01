package io.opencelium.core.workflow.check;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.assertj.core.groups.Tuple;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.WithoutBackgroundWork;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check endpoint takes the body of a make and answers with the status code 200 and the lists {@code errors} and
 * {@code warnings}. An error has the alias of its node, its JSON Pointer in the body, its code and the fixed message
 * of the code, and a warning has the same form. The endpoint names each error of 1 request, 100 or less, and core
 * keeps nothing. A session JWT is sufficient, also without a role. A reference that its node cannot read is an error,
 * and a make refuses such a workflow with the same errors. The same applies to a setting above an admin limit. With the
 * workflow key in the body, a setting above a limit is an error only when it differs from the stored workflow, and else a
 * warning.
 * <p>
 * A body that is not 1 JSON object, and a body with a key that occurs 2 times in 1 object, get the status code 400. A
 * body larger than 5 MB, where 1 MB is 1,048,576 bytes, gets 413, and another media type than JSON gets 415. No log line and no response holds a value of a node.
 */
@MongoIntegrationTest
@WithoutBackgroundWork
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkflowCheckIntegrationTest {

	/** The largest body: 5 MB. */
	private static final int LIMIT_BYTES = 5_242_880;

	/** An error or a warning without its message: the alias, the JSON Pointer and the code. */
	private static final Function<Map<String, Object>, Tuple> FINDING = finding -> tuple(finding.get("alias"),
			finding.get("path"), finding.get("code"));

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowCheckIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** Each test starts with the admin limits of a new installation: 24 hours and 10 full logs. */
	@BeforeEach
	void removeTheAdminLimitsOfAnotherTest() {
		mongo.getCollection("settings").deleteMany(new Document());
	}

	@Test
	void checkGivesNoErrorAndNoWarningAndKeepsNothingWhenTheWorkflowHasEachNodeType() {
		LoggedInUser sender = aMember();
		ObjectNode workflow = withEachNodeType(sender);
		Map<String, Long> before = documentsOfEachCollection();

		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow.toString());

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(errorsOf(check)).isEmpty();
		assertThat(check).bodyJson().extractingPath("$.warnings").asArray().isEmpty();
		assertThat(documentsOfEachCollection()).as("the documents of each collection").isEqualTo(before);
	}

	@Test
	void checkGivesStatus200WithTheTwoErrorsAndKeepsNothingWhenTwoNodesAreIncorrect() {
		String sessionJwt = sessionJwtOfAMember();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("request_1", "{ \"type\": \"request\", \"method\": \"GET\" }");
		nodes.put("parallel_1", "{ \"type\": \"parallel\", \"colour\": \"red\" }");
		Map<String, Long> before = documentsOfEachCollection();

		MvcTestResult check = WorkflowRequests.check(mvc, sessionJwt, WorkflowFixture.withNodes(nodes).toString());

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(errorsOf(check)).extracting(error -> error.get("alias"), error -> error.get("path"),
				error -> error.get("code"))
			.containsExactlyInAnyOrder(tuple("request_1", "/draft/nodes/request_1/url", "missing-field"),
					tuple("parallel_1", "/draft/nodes/parallel_1/colour", "unknown-field"));
		assertThat(errorsOf(check)).extracting(error -> (String) error.get("message"))
			.allSatisfy(message -> assertThat(message).isNotBlank())
			.doesNotHaveDuplicates();
		assertThat(documentsOfEachCollection()).as("the documents of each collection").isEqualTo(before);
	}

	@Test
	void checkGivesAnErrorWithoutAnAliasWhenTheErrorIsOutsideTheNodes() {
		ObjectNode workflow = WorkflowFixture.withNode("parallel_1", "{ \"type\": \"parallel\" }");
		workflow.remove("name");

		MvcTestResult check = WorkflowRequests.check(mvc, sessionJwtOfAMember(), workflow.toString());

		assertThat(check).hasStatusOk();
		assertThat(errorsOf(check)).singleElement(InstanceOfAssertFactories.map(String.class, Object.class))
			.containsOnlyKeys("path", "code", "message")
			.containsEntry("path", "/name")
			.containsEntry("code", "missing-field");
	}

	/** Without the entry of the request, its branch holds no node, so the response also has a warning. */
	@Test
	void checkGivesTheErrorOfTheNodeAndAWarningWhenTheOrderDoesNotHaveANode() {
		LoggedInUser sender = aMember();
		ObjectNode workflow = withEachNodeType(sender);
		((ArrayNode) workflow.at("/draft/order/1/body/0/then/1/branches/1")).remove(0);

		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow.toString());

		assertThat(check).hasStatusOk();
		assertThat(errorsOf(check)).extracting(FINDING)
			.containsExactly(tuple("request_1", "/draft/nodes/request_1", "node-not-in-order"));
		assertThat(warningsOf(check)).extracting(FINDING)
			.containsExactly(tuple("parallel_1", "/draft/order/1/body/0/then/1/branches/1", "block-empty"));
	}

	@Test
	void checkGivesAnErrorWhenAnAliasOccurs2TimesInTheOrder() {
		LoggedInUser sender = aMember();
		ObjectNode workflow = withEachNodeType(sender);
		((ArrayNode) workflow.at("/draft/order")).addObject().put("alias", "loop_1").putArray("body");

		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow.toString());

		assertThat(check).hasStatusOk();
		assertThat(errorsOf(check)).extracting(FINDING)
			.containsExactly(tuple("loop_1", "/draft/order/2/alias", "alias-repeated"));
	}

	@Test
	void checkGivesTheErrorsOfTheEntryWhenALoopHasThenAndNoBody() {
		LoggedInUser sender = aMember();
		ObjectNode workflow = withEachNodeType(sender);
		ObjectNode loop = (ObjectNode) workflow.at("/draft/order/1");
		loop.set("then", loop.remove("body"));

		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow.toString());

		assertThat(check).hasStatusOk();
		assertThat(errorsOf(check)).extracting(FINDING)
			.containsExactlyInAnyOrder(tuple("loop_1", "/draft/order/1/then", "unknown-field"),
					tuple("loop_1", "/draft/order/1/body", "missing-field"));
	}

	@Test
	void checkGivesAWarningAndNoErrorWhenALoopHoldsNoNode() {
		LoggedInUser sender = aMember();
		ObjectNode workflow = withEachNodeType(sender);
		((ObjectNode) workflow.at("/draft/nodes")).putObject("loop_2").put("type", "loop")
			.put("items", "{#getTickets_1.rs.body.$.result[*]}");
		((ArrayNode) workflow.at("/draft/order")).addObject().put("alias", "loop_2").putArray("body");

		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow.toString());

		assertThat(check).hasStatusOk();
		assertThat(errorsOf(check)).isEmpty();
		assertThat(warningsOf(check)).singleElement(InstanceOfAssertFactories.map(String.class, Object.class))
			.containsOnlyKeys("alias", "path", "code", "message")
			.containsEntry("alias", "loop_2")
			.containsEntry("path", "/draft/order/2")
			.containsEntry("code", "block-empty")
			.hasEntrySatisfying("message", message -> assertThat((String) message).isNotBlank());
	}

	@Test
	void checkGivesTheErrorOfTheLoopWhenItsItemsNameAnUnknownNode() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		((ObjectNode) workflow.at("/draft/nodes/loop_1")).put("items", "{#getTicket_9.rs.body.$.result[*]}");

		MvcTestResult check = WorkflowRequests.check(mvc, sessionJwtOfAMember(), workflow.toString());

		assertThat(check).hasStatusOk();
		assertThat(errorsOf(check)).singleElement(InstanceOfAssertFactories.map(String.class, Object.class))
			.containsOnlyKeys("alias", "path", "code", "message")
			.containsEntry("alias", "loop_1")
			.containsEntry("path", "/draft/nodes/loop_1/items")
			.containsEntry("code", "reference-unknown-node")
			.hasEntrySatisfying("message", message -> assertThat((String) message).isNotBlank());
		assertThat(warningsOf(check)).isEmpty();
	}

	/** Each error of a reference has its own message, so an OpenCelium user can repair the reference. */
	@Test
	void checkGivesTheErrorOfEachReaderWhenTheReferencesOfAWorkflowBreakEachRule() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "getTickets_1", "\"{#createCI_1[*].rs.body.$.id}\"");
		WorkflowFixture.setRequestBody(workflow, "createCI_1", "\"{#getTicket_9.rs.body.$.id}\"");
		WorkflowFixture.setRequestBody(workflow, "skipTicket_1", "\"{#getTickets_1.body.$.id}\"");
		WorkflowFixture.setRequestBody(workflow, "closeTicket_1", "\"{#createCI_1[*].rs.body.$.id}\"");
		WorkflowFixture.setRequestBody(workflow, "sendReport_1", "\"{#loop_1.item.$.id}\"");

		MvcTestResult check = WorkflowRequests.check(mvc, sessionJwtOfAMember(), workflow.toString());

		assertThat(check).hasStatusOk();
		assertThat(errorsOf(check)).extracting(FINDING)
			.containsExactlyInAnyOrder(
					tuple("getTickets_1", "/draft/nodes/getTickets_1/request/body", "reference-not-before"),
					tuple("createCI_1", "/draft/nodes/createCI_1/request/body", "reference-unknown-node"),
					tuple("skipTicket_1", "/draft/nodes/skipTicket_1/request/body", "invalid-reference"),
					tuple("closeTicket_1", "/draft/nodes/closeTicket_1/request/body", "round-selector-count"),
					tuple("sendReport_1", "/draft/nodes/sendReport_1/request/body", "reference-outside-loop"));
		assertThat(errorsOf(check)).extracting(error -> (String) error.get("message"))
			.allSatisfy(message -> assertThat(message).isNotBlank())
			.doesNotHaveDuplicates();
	}

	/** The make is a save, so the test compares its response with the response of the check endpoint. */
	@Test
	void makeGivesStatus400WithTheErrorOfTheCheckAndKeepsNothingWhenAReferenceNamesALaterNode() {
		String sessionJwt = sessionJwtOfAMember();
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "getTickets_1", "\"{#sendReport_1.rs.body.$.id}\"");
		Map<String, Long> before = documentsOfEachCollection();

		MvcTestResult make = WorkflowRequests.make(mvc, sessionJwt, workflow.toString());

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(errorsOf(make)).extracting(FINDING)
			.containsExactly(tuple("getTickets_1", "/draft/nodes/getTickets_1/request/body", "reference-not-before"));
		MvcTestResult check = WorkflowRequests.check(mvc, sessionJwt, workflow.toString());
		assertThat(check).as("the check of the same workflow").hasStatusOk();
		assertThat(errorsOf(check)).as("the errors of the check").isEqualTo(errorsOf(make));
		assertThat(documentsOfEachCollection()).as("the documents of each collection").isEqualTo(before);
	}

	@Test
	void makeKeepsTheWorkflowWithAWarningOnlyForThePostNodeWhenAPostNodeAndAGetNodeHaveARetry() {
		String sessionJwt = sessionJwtOfAMember();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", aRequestWith("GET", "\"retry\": { \"maxAttempts\": 3, \"delaySeconds\": 5 }"));
		nodes.put("createCI_1", aRequestWith("POST", "\"retry\": { \"maxAttempts\": 3, \"delaySeconds\": 5 }"));
		String workflow = WorkflowFixture.withNodes(nodes).toString();
		Tuple warning = tuple("createCI_1", "/draft/nodes/createCI_1/retry", "retry-not-safe");

		MvcTestResult make = WorkflowRequests.make(mvc, sessionJwt, workflow);

		MvcTestResult read = WorkflowRequests.read(mvc, sessionJwt, WorkflowRequests.keyOf(make));
		MvcTestResult check = WorkflowRequests.check(mvc, sessionJwt, workflow);
		assertThat(warningsOf(make)).as("the warnings of the make").extracting(FINDING).containsExactly(warning);
		assertThat(warningsOf(make).getFirst().get("message")).asString().as("the message").isNotBlank();
		assertThat(warningsOf(read)).as("the warnings of the read").isEqualTo(warningsOf(make));
		assertThat(warningsOf(check)).as("the warnings of the check").isEqualTo(warningsOf(make));
		assertThat(read).bodyJson().extractingPath("$.draft.nodes.createCI_1.retry")
			.isEqualTo(Map.of("maxAttempts", 3, "delaySeconds", 5));
	}

	@Test
	void makeGivesStatus400WithTheErrorOfEachNodeAndKeepsNothingWhenEachRetryIsIncorrect() {
		String sessionJwt = sessionJwtOfAMember();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", aRequestWith("GET", "\"retry\": { \"maxAttempts\": 11, \"delaySeconds\": 5 }"));
		nodes.put("getTickets_2", aRequestWith("GET", "\"retry\": { \"maxAttempts\": 3 }"));
		nodes.put("script_1", """
				{ "type": "script", "code": "return 5;", "retry": { "maxAttempts": 3, "delaySeconds": 5 } }""");
		Map<String, Long> before = documentsOfEachCollection();

		MvcTestResult make = WorkflowRequests.make(mvc, sessionJwt, WorkflowFixture.withNodes(nodes).toString());

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(errorsOf(make)).extracting(FINDING)
			.containsExactlyInAnyOrder(
					tuple("getTickets_1", "/draft/nodes/getTickets_1/retry/maxAttempts", "outside-limits"),
					tuple("getTickets_2", "/draft/nodes/getTickets_2/retry/delaySeconds", "missing-field"),
					tuple("script_1", "/draft/nodes/script_1/retry", "unknown-field"));
		assertThat(documentsOfEachCollection()).as("the documents of each collection").isEqualTo(before);
	}

	@Test
	void makeKeepsTheSplitWithoutADefaultValueWhenItIsCorrect() {
		String sessionJwt = sessionJwtOfAMember();
		String workflow = WorkflowFixture.withNode("createTickets_1", aRequestWithTheSplitAt("$.tickets")).toString();

		MvcTestResult make = WorkflowRequests.make(mvc, sessionJwt, workflow);

		MvcTestResult read = WorkflowRequests.read(mvc, sessionJwt, WorkflowRequests.keyOf(make));
		assertThat(read).bodyJson().extractingPath("$.draft.nodes.createTickets_1.split")
			.isEqualTo(Map.of("list", "$.tickets", "maxItems", 100));
		assertThat(errorsOf(WorkflowRequests.check(mvc, sessionJwt, workflow))).as("the errors of the check").isEmpty();
	}

	@Test
	void makeGivesStatus400WithTheErrorOfEachNodeAndKeepsNothingWhenASplitNamesNoPlaceAndAScriptHasASplit() {
		String sessionJwt = sessionJwtOfAMember();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("createTickets_1", aRequestWithTheSplitAt("$.other"));
		nodes.put("createTickets_2", aRequestWithTheSplitAt("$.tickets"));
		nodes.put("script_1", "{ \"type\": \"script\", \"code\": \"return 5;\", \"split\": { \"list\": \"$.tickets\" } }");
		String workflow = WorkflowFixture.withNodes(nodes).toString();
		Map<String, Long> before = documentsOfEachCollection();

		MvcTestResult make = WorkflowRequests.make(mvc, sessionJwt, workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(errorsOf(make)).extracting(FINDING)
			.containsExactlyInAnyOrder(
					tuple("createTickets_1", "/draft/nodes/createTickets_1/split/list", "split-list-place"),
					tuple("script_1", "/draft/nodes/script_1/split", "unknown-field"));
		assertThat(errorsOf(make)).extracting(error -> (String) error.get("message"))
			.as("the messages")
			.allSatisfy(message -> assertThat(message).isNotBlank());
		assertThat(errorsOf(WorkflowRequests.check(mvc, sessionJwt, workflow))).as("the errors of the check")
			.isEqualTo(errorsOf(make));
		assertThat(documentsOfEachCollection()).as("the documents of each collection").isEqualTo(before);
	}

	@Test
	void makeKeepsTheDescriptionOf1ElementWhenItsReferencesHave1SourceList() {
		String sessionJwt = sessionJwtOfAMember();
		String workflow = WorkflowFixture.withNode("createTickets_1", aRequestWithTheElement("""
				{ "id": "{#webhook.body.$.tickets[*].id}", "title": "{#webhook.body.$.tickets[*].title?}" }""")).toString();

		MvcTestResult make = WorkflowRequests.make(mvc, sessionJwt, workflow);

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
		MvcTestResult read = WorkflowRequests.read(mvc, sessionJwt, WorkflowRequests.keyOf(make));
		assertThat(read).bodyJson().extractingPath("$.draft.nodes.createTickets_1.request.body.tickets")
			.isEqualTo(List.of(Map.of("id", "{#webhook.body.$.tickets[*].id}", "title",
					"{#webhook.body.$.tickets[*].title?}")));
		assertThat(errorsOf(WorkflowRequests.check(mvc, sessionJwt, workflow))).as("the errors of the check").isEmpty();
	}

	@Test
	void makeGivesStatus400WithTheErrorOfEachNodeAndKeepsNothingWhenAnElementFormHasNoOr2SourceLists() {
		String sessionJwt = sessionJwtOfAMember();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("createTickets_1", aRequestWithTheElement("""
				{ "id": "{#webhook.body.$.tickets[*].id}", "title": "{#webhook.body.$.users[*].title}" }"""));
		nodes.put("createTickets_2", aRequestWithTheElement("{ \"id\": \"{#webhook.body.$.id}\" }"));
		nodes.put("createTickets_3", aRequestWithTheSplitAt("$.other"));
		String workflow = WorkflowFixture.withNodes(nodes).toString();
		Map<String, Long> before = documentsOfEachCollection();

		MvcTestResult make = WorkflowRequests.make(mvc, sessionJwt, workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(errorsOf(make)).extracting(FINDING)
			.containsExactlyInAnyOrder(
					tuple("createTickets_1", "/draft/nodes/createTickets_1/split/list", "split-source-list"),
					tuple("createTickets_2", "/draft/nodes/createTickets_2/split/list", "split-source-list"),
					tuple("createTickets_3", "/draft/nodes/createTickets_3/split/list", "split-list-place"));
		assertThat(errorsOf(make)).extracting(error -> (String) error.get("message"))
			.as("the messages")
			.allSatisfy(message -> assertThat(message).isNotBlank());
		assertThat(errorsOf(WorkflowRequests.check(mvc, sessionJwt, workflow))).as("the errors of the check")
			.isEqualTo(errorsOf(make));
		assertThat(documentsOfEachCollection()).as("the documents of each collection").isEqualTo(before);
	}

	@Test
	void makeKeepsTheWorkflowWhenALaterNodeSelectsTheRequestsOfADividedNode() {
		String sessionJwt = sessionJwtOfAMember();
		String workflow = withAReaderOfADividedNode("{#createTickets_1[*].rs.body.$.id}",
				"{#createTickets_1[-1].rs.status}", "{#createTickets_1[1].rq.body.$.tickets}",
				"{#createTickets_1[*].failed}", "{#createTickets_1.failed}");

		MvcTestResult make = WorkflowRequests.make(mvc, sessionJwt, workflow);

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
		MvcTestResult read = WorkflowRequests.read(mvc, sessionJwt, WorkflowRequests.keyOf(make));
		assertThat(read).bodyJson().extractingPath("$.draft.nodes.sendReport_1.request.body[0]")
			.isEqualTo("{#createTickets_1[*].rs.body.$.id}");
		assertThat(errorsOf(WorkflowRequests.check(mvc, sessionJwt, workflow))).as("the errors of the check").isEmpty();
	}

	@Test
	void makeGivesStatus400OnlyForTheReferencesWithoutARequestSelectorWhenALaterNodeReadsADividedNode() {
		String sessionJwt = sessionJwtOfAMember();
		String workflow = withAReaderOfADividedNode("{#createTickets_1[*].rs.body.$.id}",
				"{#createTickets_1.rs.body.$.id}", "{#createTickets_1.failed}", "{#createTickets_1.rq.body.$.tickets}");
		Map<String, Long> before = documentsOfEachCollection();

		MvcTestResult make = WorkflowRequests.make(mvc, sessionJwt, workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(errorsOf(make)).extracting(FINDING)
			.containsExactlyInAnyOrder(
					tuple("sendReport_1", "/draft/nodes/sendReport_1/request/body/1", "round-selector-count"),
					tuple("sendReport_1", "/draft/nodes/sendReport_1/request/body/3", "round-selector-count"));
		assertThat(errorsOf(WorkflowRequests.check(mvc, sessionJwt, workflow))).as("the errors of the check")
			.isEqualTo(errorsOf(make));
		assertThat(documentsOfEachCollection()).as("the documents of each collection").isEqualTo(before);
	}

	private static String withAReaderOfADividedNode(String... references) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("createTickets_1", aRequestWithTheSplitAt("$.tickets"));
		nodes.put("sendReport_1", aRequestWith("POST",
				"\"request\": { \"body\": [ \"" + String.join("\", \"", references) + "\" ] }"));
		return WorkflowFixture.withNodes(nodes).toString();
	}

	private static String aRequestWithTheSplitAt(String list) {
		return aRequestWith("POST", "\"split\": { \"list\": \"" + list + "\", \"maxItems\": 100 }, "
				+ "\"request\": { \"body\": { \"tickets\": \"{#webhook.body.$.tickets}\" } }");
	}

	private static String aRequestWithTheElement(String entry) {
		return aRequestWith("POST", "\"split\": { \"list\": \"$.tickets\", \"maxItems\": 100 }, "
				+ "\"request\": { \"body\": { \"tickets\": [ " + entry + " ] } }");
	}

	/** The make is a save, so the test compares its response with the response of the check endpoint. */
	@Test
	void checkGivesStatus200WithTheErrorsOfTheMakeAndKeepsNothingWhenEachNumberIsAboveItsAdminLimit() {
		String sessionJwt = sessionJwtOfAMember();
		ObjectNode workflow = WorkflowFixture.withSettings("""
				{ "maxDurationSeconds": 90000, "fullLog": { "enabled": true, "keepSuccessful": 11, "keepFailed": 12 } }
				""");
		Map<String, Long> before = documentsOfEachCollection();

		MvcTestResult check = WorkflowRequests.check(mvc, sessionJwt, workflow.toString());

		assertThat(check).hasStatusOk();
		assertThat(errorsOf(check)).extracting(FINDING)
			.containsExactlyInAnyOrder(aboveTheLimit("maxDurationSeconds"), aboveTheLimit("fullLog/keepSuccessful"),
					aboveTheLimit("fullLog/keepFailed"));
		assertThat(warningsOf(check)).as("the warnings").isEmpty();
		MvcTestResult make = WorkflowRequests.make(mvc, sessionJwt, workflow.toString());
		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(errorsOf(make)).as("the errors of the make").isEqualTo(errorsOf(check));
		assertThat(documentsOfEachCollection()).as("the documents of each collection").isEqualTo(before);
	}

	/** After the save, an installation admin lowers the 2 limits below the stored choices. The body changes 1 of them. */
	@Test
	void checkComparesTheSettingsWithTheStoredWorkflowOnlyWhenTheBodyHasTheWorkflowKey() {
		String sessionJwt = sessionJwtOfAMember();
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt,
				WorkflowFixture.withSettings("{ \"maxDurationSeconds\": 7200, \"fullLog\": { \"keepFailed\": 8 } }")
					.toString()));
		SettingsRequests.set(mvc, "runs.max-duration-hours", "1");
		SettingsRequests.set(mvc, "runs.max-full-logs", "5");
		ObjectNode workflow = WorkflowFixture
			.withSettings("{ \"maxDurationSeconds\": 7200, \"fullLog\": { \"keepFailed\": 7 } }");

		MvcTestResult withoutTheKey = WorkflowRequests.check(mvc, sessionJwt, workflow.toString());
		MvcTestResult withTheKey = WorkflowRequests.check(mvc, sessionJwt, workflow.put("key", key).toString());

		assertThat(withoutTheKey).as("the check without the key").hasStatusOk();
		assertThat(errorsOf(withoutTheKey)).as("the errors without the key").extracting(FINDING)
			.containsExactlyInAnyOrder(aboveTheLimit("maxDurationSeconds"), aboveTheLimit("fullLog/keepFailed"));
		assertThat(warningsOf(withoutTheKey)).as("the warnings without the key").isEmpty();
		assertThat(withTheKey).as("the check with the key").hasStatusOk();
		assertThat(errorsOf(withTheKey)).as("the errors with the key").extracting(FINDING)
			.containsExactly(aboveTheLimit("fullLog/keepFailed"));
		assertThat(warningsOf(withTheKey)).as("the warnings with the key").extracting(FINDING)
			.containsExactly(aboveTheLimit("maxDurationSeconds"));
	}

	/** The marker is in the text before a reference, in a path, in an alias, and in a reference with a wrong form. */
	@Test
	void checkShowsNoValueInTheResponseAndInTheLogWhenReferencesAreIncorrect(CapturedOutput output) {
		String marker = marker();
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "createCI_1", """
				[ "Bearer MARKER {#sendReport_1.rs.body.$['MARKER']}", "{#MARKER.rs.body.$.id}", "{#createCI_1.MARKER}" ]
				""".replace("MARKER", marker));

		MvcTestResult check = WorkflowRequests.check(mvc, sessionJwtOfAMember(), workflow.toString());

		assertThat(check).hasStatusOk();
		String body = "/draft/nodes/createCI_1/request/body";
		assertThat(errorsOf(check)).extracting(FINDING)
			.containsExactlyInAnyOrder(tuple("createCI_1", body + "/0", "reference-not-before"),
					tuple("createCI_1", body + "/1", "reference-unknown-node"),
					tuple("createCI_1", body + "/2", "invalid-reference"));
		assertThat(check).bodyText().doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/** A media type with a character set is also JSON. */
	@Test
	void checkGivesStatus415WhenTheMediaTypeIsNotJson() {
		String sessionJwt = sessionJwtOfAMember();
		String body = WorkflowFixture.withNode("parallel_1", "{ \"type\": \"parallel\" }").toString();

		LoginRequests.assertProblem(checkWithMediaType(sessionJwt, "text/plain", body),
				HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertThat(checkWithMediaType(sessionJwt, "application/json;charset=UTF-8", body)).hasStatusOk();
	}

	@Test
	void checkGives100ErrorsWhen101NodesAreIncorrect() {
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int i = 0; i < 101; i++) {
			nodes.put("parallel_" + i, "{ \"type\": \"parallel\", \"colour\": \"red\" }");
		}

		MvcTestResult check = WorkflowRequests.check(mvc, sessionJwtOfAMember(),
				WorkflowFixture.withNodes(nodes).toString());

		assertThat(check).hasStatusOk();
		assertThat(errorsOf(check)).hasSize(100);
	}

	/** Each incorrect value is the marker, and each node breaks the same rule, so the 2 messages are equal. */
	@Test
	void checkShowsNoValueInTheResponseAndInTheLogWhenNodesWithValuesAreIncorrect(CapturedOutput output) {
		String marker = marker();
		String node = """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets", "colour": "MARKER",
				  "request": { "header": { "X-Api-Key": "MARKER" }, "body": { "text": "MARKER" } } }
				""".replace("MARKER", marker);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("request_1", node);
		nodes.put("request_2", node);

		MvcTestResult check = WorkflowRequests.check(mvc, sessionJwtOfAMember(),
				WorkflowFixture.withNodes(nodes).toString());

		assertThat(check).hasStatusOk();
		assertThat(errorsOf(check)).hasSize(2)
			.allSatisfy(error -> assertThat(error).containsEntry("code", "unknown-field"))
			.extracting(error -> error.get("message"))
			.containsOnly(errorsOf(check).getFirst().get("message"));
		assertThat(check).bodyText().doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatCoreRefuses")
	void checkGivesStatus400WhenTheBodyRepeatsAKeyOrIsNoJsonObject(String form, String body) {
		MvcTestResult check = WorkflowRequests.check(mvc, sessionJwtOfAMember(), body);

		LoginRequests.assertProblem(check, HttpStatus.BAD_REQUEST, "invalid-workflow-body");
	}

	static Stream<Arguments> bodiesThatCoreRefuses() {
		String workflow = WorkflowFixture.withNode("parallel_1", "{ \"type\": \"parallel\" }").toString();
		String node = "\"parallel_1\":{\"type\":\"parallel\"}";
		return Stream.of(arguments("an alias 2 times in nodes", workflow.replace(node, node + "," + node)),
				arguments("a key 2 times in the body of a request",
						WorkflowFixture.withNode("request_1", """
								{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
								  "request": { "body": { "first": "a", "second": "b" } } }
								""").toString().replace("second", "first")),
				arguments("a list", "[" + workflow + "]"), arguments("no JSON", "nodes"), arguments("no body", ""),
				arguments("a text after the object", workflow + " x"));
	}

	/** The marker is a text without quotes, so the JSON parser stops at it. */
	@Test
	void checkShowsNoValueInTheResponseAndInTheLogWhenTheBodyIsNoJson(CapturedOutput output) {
		String marker = marker();

		MvcTestResult check = WorkflowRequests.check(mvc, sessionJwtOfAMember(),
				"{ \"name\": \"A\", \"draft\": { \"nodes\": { \"request_1\": { \"url\": " + marker + " } } } }");

		LoginRequests.assertProblem(check, HttpStatus.BAD_REQUEST, "invalid-workflow-body");
		assertThat(check).bodyText().doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	@Test
	void checkGivesNoErrorWhenTheBodyHas5Mb() {
		MvcTestResult check = WorkflowRequests.check(mvc, sessionJwtOfAMember(), WorkflowFixture.ofSize(LIMIT_BYTES));

		assertThat(check).hasStatusOk();
		assertThat(errorsOf(check)).isEmpty();
	}

	@Test
	void checkGivesStatus413WhenTheBodyIsOneByteLargerThan5Mb() {
		MvcTestResult check = WorkflowRequests.check(mvc, sessionJwtOfAMember(),
				WorkflowFixture.ofSize(LIMIT_BYTES + 1));

		LoginRequests.assertProblem(check, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
	}

	@Test
	void checkNeedsASessionJwtAndNoRoleWhenAnOpenCeliumUserSendsAWorkflow() {
		String body = WorkflowFixture.withNode("parallel_1", "{ \"type\": \"parallel\" }").toString();
		String withoutARole = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents).sessionJwt();

		MvcTestResult check = WorkflowRequests.check(mvc, withoutARole, body);
		MvcTestResult withoutASession = mvc.post().uri(WorkflowRequests.CHECK_PATH)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();

		assertThat(check).hasStatusOk();
		assertThat(errorsOf(check)).isEmpty();
		assertThat(withoutASession).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	private static String aRequestWith(String method, String field) {
		return "{ \"type\": \"request\", \"method\": \"" + method + "\", \"url\": \"https://api.example.com/tickets\", "
				+ field + " }";
	}

	private String sessionJwtOfAMember() {
		return aMember().sessionJwt();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** A workflow with each node type, whose connector operations have a new connector of the sender. */
	private ObjectNode withEachNodeType(LoggedInUser sender) {
		return WorkflowFixture.withEachNodeType(ConnectorRequests.makeWithANewInvoker(mvc, sender));
	}

	private MvcTestResult checkWithMediaType(String sessionJwt, String mediaType, String body) {
		return mvc.post().uri(WorkflowRequests.CHECK_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.header(HttpHeaders.CONTENT_TYPE, mediaType).content(body).exchange();
	}

	/** The finding of a setting above its admin limit, for example of {@code fullLog/keepFailed}. It has no alias. */
	private static Tuple aboveTheLimit(String setting) {
		return tuple(null, "/settings/" + setting, "above-admin-limit");
	}

	private static List<Map<String, Object>> errorsOf(MvcTestResult check) {
		assertThat(check).bodyJson().extractingPath("$.errors").asArray();
		return JsonPath.read(LoginRequests.bodyOf(check), "$.errors");
	}

	private static List<Map<String, Object>> warningsOf(MvcTestResult check) {
		assertThat(check).bodyJson().extractingPath("$.warnings").asArray();
		return JsonPath.read(LoginRequests.bodyOf(check), "$.warnings");
	}

	/**
	 * The number of documents of each collection of the database, by the name of the collection. Without the empty
	 * collections: the work of core at its start can make one while the first test runs.
	 */
	private Map<String, Long> documentsOfEachCollection() {
		Map<String, Long> counts = new TreeMap<>();
		for (String collection : mongo.getCollectionNames()) {
			long count = mongo.getCollection(collection).countDocuments();
			if (count > 0) {
				counts.put(collection, count);
			}
		}
		return counts;
	}

	/** A text that occurs in no other place. */
	private static String marker() {
		return "Marker" + UUID.randomUUID().toString().replace("-", "");
	}

}
