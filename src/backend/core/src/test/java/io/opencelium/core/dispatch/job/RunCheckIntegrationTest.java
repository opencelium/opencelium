package io.opencelium.core.dispatch.job;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.json.JSONException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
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
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * At the turn of a run, core examines each connector of the workflow for the owner of the workflow. The start still gives
 * the status code 201 and a waiting run. A later read of a run with an error shows the state {@code failed}, the time of the
 * turn as its end, and all errors together, 100 or less.
 * <ul>
 * <li>{@code connector-not-usable}: the owner has no {@code execute} on the connector of a node, or no connector has the
 * key. The error has the alias of the node and the path of its connector. Each node has its own error, also in an IF, in a
 * LOOP or in a branch of a Parallel.</li>
 * <li>{@code values-missing}: a required item of the connector has no value. The error also has the names of these items.
 * A connector that the owner cannot use gives only {@code connector-not-usable}.</li>
 * </ul>
 * The run record keeps its errors: a later read gives the same fields. It holds no value and no name of a connector.
 * <p>
 * In each test, the owner of the workflow does not own the connectors that give an error. The owner makes the workflow
 * while it has {@code execute} on them, and the owner of the connectors then changes something. The clock of the
 * application stands still until the end of a run.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunCheckIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final String STATUS_DESK_FILE = "status-desk.xml";

	private static final String STATUS_DESK_URL = "https://status.example.org";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunCheckIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeEach
	void resetTheClock() {
		CLOCK.set(START);
	}

	/** The access level {@code none} removes the ACL entry, and {@code view} is below {@code execute}. */
	@ParameterizedTest(name = "the access level after the save: {0}")
	@ValueSource(strings = { "none", "view" })
	void startNamesEachNodeInAFailedRunWhenTheOwnerLostExecuteOnTwoConnectors(String level) throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser connectorOwner = aMember();
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, connectorOwner);
		String tickets = ConnectorRequests.makeFromTheConnectorDesk(mvc, connectorOwner, invoker, "Desk Tickets");
		String objects = ConnectorRequests.makeFromTheConnectorDesk(mvc, connectorOwner, invoker, "Desk Objects");
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", tickets, objects);
		String key = make(owner, WorkflowFixture.withEachNodeType(tickets, objects));
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, level, tickets, objects);

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key);

		RunAssertions.assertFailed(run, RunAssertions.NO_CONNECTOR_IS_USABLE);
		assertThat(run)
			.containsOnlyKeys("run", "workflow", "startedBy", "requestedAt", "startBefore", "state", "startedAt",
					"endedAt", "stop", "restarts", "nodes", "errors", "waitReason")
			.containsEntry("startedAt", null)
			.containsEntry("nodes", null)
			.containsEntry("workflow", Map.of("key", key, "name", "Sync tickets to CMDB", "revision", 1))
			.containsEntry("requestedAt", "2030-01-02T02:00:00Z")
			.containsEntry("startBefore", "2030-01-02T03:00:00Z")
			.containsEntry("endedAt", "2030-01-02T02:00:00Z")
			.containsEntry("waitReason", null);
		assertThat(run.toString()).as("the run record, without the names of the connectors")
			.doesNotContain("Desk Tickets")
			.doesNotContain("Desk Objects");
	}

	/** The node {@code createCI_1} has a connector that the owner can use, so only the 2 other nodes have an error. */
	@Test
	void startNamesOnlyTheNodesOfTheDeletedConnectorWhenTheOwnerCanUseTheOtherConnector() throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser connectorOwner = aMember();
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, connectorOwner);
		String tickets = ConnectorRequests.makeFromTheConnectorDesk(mvc, connectorOwner, invoker, "Desk Tickets");
		String objects = ConnectorRequests.makeFromTheConnectorDesk(mvc, connectorOwner, invoker, "Desk Objects");
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", tickets, objects);
		String key = make(owner, WorkflowFixture.withEachNodeType(tickets, objects));
		assertThat(ConnectorRequests.delete(mvc, connectorOwner.sessionJwt(), tickets)).as("the delete of the connector")
			.hasStatus(HttpStatus.NO_CONTENT);

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key);

		RunAssertions.assertFailed(run, """
				[
				  { "code": "connector-not-usable", "alias": "getTickets_1",
				    "path": "/draft/nodes/getTickets_1/connector" },
				  { "code": "connector-not-usable", "alias": "updateTicket_1",
				    "path": "/draft/nodes/updateTicket_1/connector" }
				]
				""");
	}

	/**
	 * The invoker gets 2 required items and 1 item that is not required after the make of the connector, so the connector
	 * has no value for them.
	 */
	@Test
	void startGivesTheNamesOfTheItemsWhenRequiredItemsOfAConnectorHaveNoValue() throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser connectorOwner = aMember();
		String apiKey = "Key-" + UUID.randomUUID();
		String status = makeAStatusDesk(connectorOwner, apiKey);
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", status);
		String key = make(owner, WorkflowFixture.withNode("getStatus_1", operation(status)));
		replaceTheStatusDesk(connectorOwner, """

				<item name="region" access="public" required="true"/>
				<item name="token" access="protected" required="true"/>
				<item name="note" access="public"/>""");

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key);

		RunAssertions.assertFailed(run, """
				[
				  { "code": "values-missing", "alias": "getStatus_1", "path": "/draft/nodes/getStatus_1/connector",
				    "missing": ["region", "token"] }
				]
				""");
		assertThat(run.toString()).as("the run record, without the name and the values of the connector")
			.doesNotContain("Status Prod")
			.doesNotContain(apiKey)
			.doesNotContain(STATUS_DESK_URL);
	}

	/** The owner cannot use the connector, so the run record must not show the names of its items. */
	@Test
	void startGivesOnlyConnectorNotUsableWhenTheConnectorWithoutExecuteAlsoHasARequiredItemWithoutAValue()
			throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser connectorOwner = aMember();
		String status = makeAStatusDesk(connectorOwner, "Key-" + UUID.randomUUID());
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", status);
		String key = make(owner, WorkflowFixture.withNode("getStatus_1", operation(status)));
		replaceTheStatusDesk(connectorOwner, """

				<item name="region" access="public" required="true"/>""");
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "none", status);

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key);

		RunAssertions.assertFailed(run, """
				[
				  { "code": "connector-not-usable", "alias": "getStatus_1", "path": "/draft/nodes/getStatus_1/connector" }
				]
				""");
		assertThat(run.toString()).as("the run record, without the item name").doesNotContain("region");
	}

	@Test
	void startGivesAllErrorsTogetherWhenOneConnectorIsNotUsableAndTheOtherHasNoValue() throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser connectorOwner = aMember();
		String key = makeAWorkflowWithEachError(owner, connectorOwner).key();

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key);

		RunAssertions.assertFailed(run, """
				[
				  { "code": "values-missing", "alias": "getTickets_1", "path": "/draft/nodes/getTickets_1/connector",
				    "missing": ["region"] },
				  { "code": "values-missing", "alias": "updateTicket_1", "path": "/draft/nodes/updateTicket_1/connector",
				    "missing": ["region"] },
				  { "code": "connector-not-usable", "alias": "createCI_1", "path": "/draft/nodes/createCI_1/connector" }
				]
				""");
	}

	@Test
	void startGivesOneHundredErrorsWhenTheOwnerCannotUseTheConnectorOf101Nodes() {
		LoggedInUser owner = aMember();
		LoggedInUser connectorOwner = aMember();
		String connector = ConnectorRequests.makeFromTheConnectorDesk(mvc, connectorOwner,
				ConnectorRequests.uploadTheConnectorDesk(mvc, connectorOwner), "Desk Tickets");
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", connector);
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int number = 1; number <= 101; number++) {
			nodes.put("getTickets_" + number, operation(connector));
		}
		String key = make(owner, WorkflowFixture.withNodes(nodes));
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "none", connector);

		List<Map<String, Object>> errors = RunAssertions
			.errorsOfAFailed(RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key));

		assertThat(errors).as("the errors of the run").hasSize(100)
			.allSatisfy(error -> assertThat(error).containsEntry("code", "connector-not-usable"));
		assertThat(errors).extracting(error -> error.get("alias")).as("the aliases of the errors")
			.doesNotHaveDuplicates()
			.isSubsetOf(nodes.keySet());
	}

	/**
	 * The checks read 100 connectors at a time. The owner of the workflow owns the connectors of the first 100 nodes, and
	 * lost {@code execute} on the connector of the last node.
	 */
	@Test
	void startNamesTheLastNodeWhenTheOwnerCannotUseOnlyThe101stConnector() throws JSONException {
		LoggedInUser owner = aMember();
		LoggedInUser connectorOwner = aMember();
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int number = 1; number <= 100; number++) {
			nodes.put("getTickets_" + number, operation(
					ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Desk Tickets " + number)));
		}
		String objects = ConnectorRequests.makeWithANewInvoker(mvc, connectorOwner);
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", objects);
		nodes.put("getObjects_1", operation(objects));
		String key = make(owner, WorkflowFixture.withNodes(nodes));
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "none", objects);

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key);

		RunAssertions.assertFailed(run, """
				[
				  { "code": "connector-not-usable", "alias": "getObjects_1",
				    "path": "/draft/nodes/getObjects_1/connector" }
				]
				""");
	}

	/**
	 * The names of all errors together have 10,000 characters or less, and each name here has 100 characters. The 5 nodes
	 * have the same connector, so each of the 5 errors could have the same names.
	 *
	 * @param items the number of required items without a value
	 * @param names the number of item names in each of the 5 errors, in any order; an error without a name has no field
	 *              {@code missing}
	 */
	@ParameterizedTest(name = "{0} items without a value")
	@MethodSource("itemNamesOfFiveErrors")
	void startGivesEachErrorAndLeavesOutItemNamesWhenTheNamesHaveMoreThan10000Characters(int items,
			List<Integer> names) {
		LoggedInUser owner = aMember();
		LoggedInUser connectorOwner = aMember();
		String status = makeAStatusDesk(connectorOwner, "Key-" + UUID.randomUUID());
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", status);
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int number = 1; number <= 5; number++) {
			nodes.put("getStatus_" + number, operation(status));
		}
		String key = make(owner, WorkflowFixture.withNodes(nodes));
		replaceTheStatusDesk(connectorOwner, requiredItems(items));

		List<Map<String, Object>> errors = RunAssertions
			.errorsOfAFailed(RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key));

		assertThat(errors).extracting(error -> error.get("alias")).as("the aliases of the errors")
			.containsExactlyInAnyOrderElementsOf(nodes.keySet());
		assertThat(errors).allSatisfy(error -> assertThat(error).containsEntry("code", "values-missing"));
		assertThat(errors).extracting(error -> error.containsKey("missing") ? ((List<?>) error.get("missing")).size() : 0)
			.as("the number of item names in each error")
			.containsExactlyInAnyOrderElementsOf(names);
	}

	static Stream<Arguments> itemNamesOfFiveErrors() {
		return Stream.of(arguments(40, List.of(40, 40, 20, 0, 0)), arguments(4000, List.of(100, 0, 0, 0, 0)));
	}

	/**
	 * After the end of the run, the owner gets {@code execute} again, and the latest start time of the run goes by. The
	 * default admin reads then, because the session JWT of the owner is no longer valid at that time.
	 */
	@Test
	void readGivesTheSameFailedRunWhenTheOwnerGetsExecuteAgainAndTheLatestStartTimeIsOver() {
		LoggedInUser owner = aMember();
		LoggedInUser connectorOwner = aMember();
		WorkflowWithEachError workflow = makeAWorkflowWithEachError(owner, connectorOwner);
		Map<String, Object> failed = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow.key());
		assertThat(RunAssertions.errorsOfAFailed(failed)).as("the errors of the run").hasSize(3);
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", workflow.connectorWithoutExecute());

		MvcTestResult readOfTheOwner = RunRequests.read(mvc, owner.sessionJwt(), (String) failed.get("run"));
		CLOCK.advance(Duration.ofHours(2));
		Map<String, Object> laterRead = RunRequests.readAsTheDefaultAdmin(mvc, (String) failed.get("run"));

		assertThat(readOfTheOwner).as("the read after the new access level").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(readOfTheOwner)).as("the read after the new access level")
			.isEqualTo(failed);
		assertThat(laterRead).as("the read after the latest start time").isEqualTo(failed);
	}

	/**
	 * A workflow of the owner with each node type. The connector of {@code getTickets_1} and {@code updateTicket_1} has no
	 * value for the required item {@code region}, and the owner has no access to the connector of {@code createCI_1}.
	 */
	private WorkflowWithEachError makeAWorkflowWithEachError(LoggedInUser owner, LoggedInUser connectorOwner) {
		String status = makeAStatusDesk(connectorOwner, "Key-" + UUID.randomUUID());
		String objects = ConnectorRequests.makeFromTheConnectorDesk(mvc, connectorOwner,
				ConnectorRequests.uploadTheConnectorDesk(mvc, connectorOwner), "Desk Objects");
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", status, objects);
		String key = make(owner, WorkflowFixture.withEachNodeType(status, objects));
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "none", objects);
		replaceTheStatusDesk(connectorOwner, """

				<item name="region" access="public" required="true"/>""");
		return new WorkflowWithEachError(key, objects);
	}

	/** Uploads the invoker {@code Status Desk} for the OpenCelium user, and makes a connector with its 2 values. */
	private String makeAStatusDesk(LoggedInUser user, String apiKey) {
		String invokerKey = InvokerChanges.upload(mvc, user, STATUS_DESK_FILE,
				InvokerFiles.statusDesk("{url}/status", true, ""));
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, user.sessionJwt(),
				ConnectorRequests.body("Status Prod", invokerKey, Map.of("url", STATUS_DESK_URL, "apiKey", apiKey))
					.toString()));
	}

	/** The XML text of public required items, each with a name of 100 characters. */
	private static String requiredItems(int number) {
		return IntStream.range(0, number)
			.mapToObj(item -> "<item name=\"%s%04d\" access=\"public\" required=\"true\"/>".formatted("n".repeat(96), item))
			.collect(Collectors.joining("\n"));
	}

	/** Replaces the invoker {@code Status Desk} of the OpenCelium user with one that has more items. */
	private void replaceTheStatusDesk(LoggedInUser user, String moreItems) {
		MvcTestResult replace = InvokerRequests.uploadWithReplace(mvc, user.sessionJwt(), InvokerRequests
			.xmlFile(STATUS_DESK_FILE, InvokerFiles.statusDesk("{url}/status", true, moreItems)));
		assertThat(InvokerRequests.keysOf(replace)).as("the invoker keys of the upload").hasSize(1);
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	/** The JSON text of a connector operation with only its necessary fields. */
	private static String operation(String connector) {
		return """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/tickets" }
				""".formatted(connector);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/**
	 * @param key                     the workflow key
	 * @param connectorWithoutExecute the key of the connector that the owner of the workflow cannot use
	 */
	private record WorkflowWithEachError(String key, String connectorWithoutExecute) {

	}

}
