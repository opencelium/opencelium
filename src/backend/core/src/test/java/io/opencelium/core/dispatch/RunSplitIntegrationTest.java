package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// The first node reads the tickets, the second one sends them in parts, and the third one shows that the run goes on.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunSplitIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String GET_TICKETS = "GET /tickets";

	private static final String SEND_TICKETS = "POST /tickets/bulk";

	private static final String NOTIFY = "POST /messages";

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunSplitIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private LoggedInUser owner;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void answerEachRequestAndLogIn() {
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 9001 }")));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@Test
	void theExternalSystemGets100And100And50TicketsInTheirOrderWhen250TicketsHaveTheLimit100() {
		answerTheTickets(250);

		Map<String, Object> run = run("{ \"list\": \"$.tickets\", \"maxItems\": 100 }");

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node").containsEntry("state", "done");
		assertThat(requests()).containsExactly(GET_TICKETS, SEND_TICKETS, SEND_TICKETS, SEND_TICKETS, NOTIFY);
		assertThat(idsOfTheParts()).containsExactly(numbers(1, 100), numbers(101, 200), numbers(201, 250));
		assertThat(partsOfTheList()).allSatisfy(body -> {
			assertThat(body.propertyNames()).containsExactlyInAnyOrder("source", "tickets");
			assertThat(body.at("/source").asString()).isEqualTo("nightly");
		});
		assertThat(run.toString()).as("the run record").doesNotContain("Broken printer");
	}

	@Test
	void theNextNodeStartsWithoutARequestOfTheDividedNodeWhenTheListIsEmpty() {
		answerTheTickets(0);

		Map<String, Object> run = run("{ \"list\": \"$.tickets\", \"maxItems\": 100 }");

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node").containsEntry("state", "done");
		assertThat(nodesOf(run).get("notify_1")).as("the next node").containsEntry("state", "done");
		assertThat(requests()).containsExactly(GET_TICKETS, NOTIFY);
	}

	@Test
	void theExternalSystemGets1RequestWithTheEmptyListWhenWhenEmptyIsSend() {
		answerTheTickets(0);

		Map<String, Object> run = run("{ \"list\": \"$.tickets\", \"maxItems\": 100, \"whenEmpty\": \"send\" }");

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(requests()).containsExactly(GET_TICKETS, SEND_TICKETS, NOTIFY);
		assertThat(partsOfTheList())
			.containsExactly(JSON.readTree("{ \"source\": \"nightly\", \"tickets\": [] }"));
	}

	/// The first node is correct, and it must not send its request either.
	@Test
	void theRunFailsBeforeItsFirstRequestWhenTheOperationOfTheDividedNodeHasPaging() {
		String invoker = InvokerChanges.upload(mvc, owner, "issue-tracker.xml", InvokerFiles.paginationExample());
		String connector = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Tracker", invoker, Map.of("url", external.url())).toString()));
		String divided = """
				{ "type": "operation", "connector": "%s", "operation": "searchIssues", "method": "POST",
				  "url": "{url}/rest/api/3/search", "split": { "list": "$.tickets", "maxItems": 100 },
				  "request": { "body": { "tickets": "{#getTickets_1.rs.body.$.tickets}" } } }""".formatted(connector);

		Map<String, Object> run = start(make(divided));

		assertThat(run).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", null)
			.containsEntry("nodes",
					Map.of("getTickets_1", NOT_STARTED, "createTickets_1", NOT_STARTED, "notify_1", NOT_STARTED));
		assertThat(singleErrorOf(run)).as("the error").containsEntry("alias", "createTickets_1")
			.containsEntry("path", "/draft/nodes/createTickets_1/split")
			.containsEntry("code", "split-with-paging");
		assertThat(requests()).isEmpty();
	}

	/// The engine has the limits of the field a second time.
	@Test
	void theRunIsCompletedWhenTheNodeHasTheLowestOrTheHighestLimitThatASaveAccepts() {
		answerTheTickets(3);

		assertThat(run("{ \"list\": \"$.tickets\", \"maxItems\": 1 }")).as("the lowest limit")
			.containsEntry("state", "completed");
		assertThat(run("{ \"list\": \"$.tickets\", \"maxItems\": 100000 }")).as("the highest limit")
			.containsEntry("state", "completed");

		assertThat(idsOfTheParts()).containsExactly(numbers(1, 1), numbers(2, 2), numbers(3, 3), numbers(1, 3));
	}

	/// A save refuses each of these values, so the test changes the stored workflow.
	@ParameterizedTest(name = "{1} at {0}")
	@MethodSource("splitsThatNoSaveAccepts")
	void theRunFailsWithInternalErrorBeforeItsFirstRequestWhenTheStoredSplitIsOneThatNoSaveAccepts(String alias,
			Document split) {
		answerTheTickets(3);
		String workflow = make(createTickets(""));
		StoredWorkflows.setField(mongo, workflow, "nodes." + alias + ".split", split);

		Map<String, Object> run = start(workflow);

		assertThat(run).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", null)
			.containsEntry("nodes",
					Map.of("getTickets_1", NOT_STARTED, "createTickets_1", NOT_STARTED, "notify_1", NOT_STARTED));
		assertThat(singleErrorOf(run)).as("the error").containsEntry("code", "internal-error");
		assertThat(requests()).isEmpty();
	}

	static Stream<Arguments> splitsThatNoSaveAccepts() {
		return Stream.of(arguments("createTickets_1", new Document("list", "$.tickets").append("maxItems", 100001)),
				arguments("createTickets_1", new Document("list", "$.other")),
				arguments("createTickets_1", new Document("maxItems", 100)));
	}

	private static void answerTheTickets(int number) {
		String tickets = IntStream.rangeClosed(1, number)
			.mapToObj(id -> "{ \"id\": " + id + ", \"title\": \"Broken printer\" }")
			.collect(Collectors.joining(", ", "[ ", " ]"));
		external.server().stubFor(get(urlPathEqualTo("/tickets")).willReturn(okJson("{ \"tickets\": " + tickets + " }")));
	}

	private Map<String, Object> run(String split) {
		return start(make(createTickets("\"split\": " + split + ", ")));
	}

	private Map<String, Object> start(String workflow) {
		return RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);
	}

	private static String createTickets(String split) {
		return """
				{ "type": "request", "method": "POST", "url": "%s/tickets/bulk", %s
				  "request": { "body": { "source": "nightly", "tickets": "{#getTickets_1.rs.body.$.tickets}" } } }"""
			.formatted(external.url(), split);
	}

	private String make(String createTickets) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1",
				"{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"" + external.url() + "/tickets\" }");
		nodes.put("createTickets_1", createTickets);
		nodes.put("notify_1",
				"{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + external.url() + "/messages\" }");
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNodes(nodes).put("name", "Sync " + UUID.randomUUID()).toString()));
	}

	private static List<Integer> numbers(int first, int last) {
		return IntStream.rangeClosed(first, last).boxed().toList();
	}

	private static List<List<Integer>> idsOfTheParts() {
		return partsOfTheList().stream()
			.map(body -> body.at("/tickets").valueStream().map(ticket -> ticket.at("/id").asInt()).toList())
			.toList();
	}

	private static List<JsonNode> partsOfTheList() {
		return eventsInTheOrderOfArrival().filter(event -> textOf(event).equals(SEND_TICKETS))
			.map(event -> JSON.readTree(event.getRequest().getBodyAsString()))
			.toList();
	}

	private static List<String> requests() {
		return eventsInTheOrderOfArrival().map(RunSplitIntegrationTest::textOf).toList();
	}

	private static String textOf(ServeEvent event) {
		return event.getRequest().getMethod() + " " + event.getRequest().getUrl();
	}

	private static Stream<ServeEvent> eventsInTheOrderOfArrival() {
		return external.server().getAllServeEvents().reversed().stream();
	}

}
