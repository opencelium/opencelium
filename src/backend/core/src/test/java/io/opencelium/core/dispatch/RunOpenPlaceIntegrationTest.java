package io.opencelium.core.dispatch;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.StopScripts;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOfAFailed;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// Without the print of a failed request: the body of the make of a webhook has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class RunOpenPlaceIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	/// In real time. Core looks for a schedule at its time each second.
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private static final String NAME = "/draft/nodes/createCI_1/request/body/Name";

	private static final Map<String, Object> OPEN_NAME = Map.of("alias", "createCI_1", "path", NAME, "code",
			"stop-script", "cause", "xml-response", "message",
			"The value comes from an XML response, and a path reads only JSON.", "repair",
			"Read the full response as a text in an input of a script, for example {#getUser_1.rs.body.$}. Find the"
					+ " value in this text, and return it.");

	private static final Map<String, Object> OPEN_SCRIPT = Map.of("alias", "script_1", "path",
			"/draft/nodes/script_1", "code", "stop-script", "cause", "jump", "message", "A workflow has no jump.",
			"repair", "Build the same order with an IF or a LOOP. Then remove this script node.");

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunOpenPlaceIntegrationTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private LoggedInUser owner;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 4711, \"state\": \"open\" }")));
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheClockAndTheRequests() {
		CLOCK.set(START);
		external.server().resetRequests();
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@Test
	void startGivesAFailedRunThatNamesEachOpenPlaceWithoutARequestWhenTheWorkflowHas2() {
		String workflow = make(with2OpenPlaces());

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);

		assertThat(errorsOfAFailed(run)).containsExactlyInAnyOrder(OPEN_SCRIPT, OPEN_NAME);
		external.server().verify(0, anyRequestedFor(anyUrl()));
	}

	/// The ticket is open, so without the open place the run goes through `then` and is completed.
	@Test
	void startGivesAFailedRunWithoutARequestWhenTheOpenPlaceIsInTheBranchThatTheRunDoesNotReach() {
		ObjectNode workflow = WorkflowFixture.withAnIfAndAParallel();
		WorkflowFixture.setRequestBody(workflow, "skipTicket_1",
				"{ \"ticket\": " + StopScripts.inAField(StopScripts.lastLine("unknown-source")) + " }");

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), make(workflow));

		assertThat(errorsOfAFailed(run)).containsExactly(Map.of("alias", "skipTicket_1", "path",
				"/draft/nodes/skipTicket_1/request/body/ticket", "code", "stop-script", "cause", "unknown-source",
				"message", "The old file does not tell correctly which step or field gives the value.", "repair",
				"Enter the reference to the node and its field."));
		external.server().verify(0, anyRequestedFor(anyUrl()));
	}

	@Test
	void callOfAWebhookGivesAFailedRunThatNamesEachOpenPlaceWithoutARequestWhenTheWorkflowHas2() throws Exception {
		Webhook webhook = WebhookCalls.make(mvc, owner.sessionJwt(), make(with2OpenPlaces()), "link-and-key");

		HttpResponse<String> call = new WebhookCalls(port).withTheHeader(webhook);

		Map<String, Object> run = RunRequests.awaitTheEnd(mvc, WebhookCalls.runOf(call));
		assertThat(errorsOfAFailed(run)).containsExactlyInAnyOrder(OPEN_SCRIPT, OPEN_NAME);
		external.server().verify(0, anyRequestedFor(anyUrl()));
	}

	@Test
	void aScheduleGivesAFailedRunThatNamesEachOpenPlaceWithoutARequestWhenTheWorkflowHas2() {
		String schedule = ScheduleRequests.keyOf(ScheduleRequests.make(mvc, owner.sessionJwt(),
				ScheduleRequests.makeBody(make(with2OpenPlaces()), "Each minute", "0 * * * * *", true)));

		CLOCK.advance(Duration.ofMinutes(1));

		String started = await().atMost(LONGEST_WAIT).until(() -> lastRunOf(schedule), Objects::nonNull);
		assertThat(errorsOfAFailed(RunRequests.awaitTheEnd(mvc, started)))
			.containsExactlyInAnyOrder(OPEN_SCRIPT, OPEN_NAME);
		external.server().verify(0, anyRequestedFor(anyUrl()));
	}

	@Test
	void startGivesTheCauseAndTheRepairOnlyForTheOpenPlaceWhenAConnectorIsNotUsableToo() {
		String connector = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner,
				ConnectorRequests.uploadTheConnectorDesk(mvc, owner), "Desk Tickets");
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("script_1", StopScripts.asANode(StopScripts.lastLine("jump")));
		nodes.put("getTickets_1", """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/tickets" }
				""".formatted(connector));
		String workflow = make(WorkflowFixture.withNodes(nodes));
		assertThat(ConnectorRequests.delete(mvc, owner.sessionJwt(), connector)).as("the delete of the connector")
			.hasStatus(HttpStatus.NO_CONTENT);

		List<Map<String, Object>> errors = errorsOfAFailed(
				RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow));

		assertThat(errors).as("the errors of the run").hasSize(2);
		assertThat(errors.getFirst()).as("the error of the connector")
			.containsOnlyKeys("alias", "path", "code", "message")
			.containsEntry("code", "connector-not-usable");
		assertThat(errors.getLast()).as("the error of the open place").isEqualTo(OPEN_SCRIPT);
	}

	@Test
	void startSendsTheRequestsOnlyAfterTheRepairOfTheLastOpenPlaceWhenTheOwnerRepairsOneAfterTheOther() {
		String workflow = make(with2OpenPlaces());

		patch(workflow, "\"1\"", """
				[ { "op": "remove", "path": "/draft/nodes/script_1" }, { "op": "remove", "path": "/draft/order/1" } ]
				""");
		Map<String, Object> afterTheFirst = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);

		assertThat(errorsOfAFailed(afterTheFirst)).as("the errors after the first repair").containsExactly(OPEN_NAME);
		external.server().verify(0, anyRequestedFor(anyUrl()));

		patch(workflow, "\"2\"", "[ { \"op\": \"replace\", \"path\": \"" + NAME + "\", \"value\": \"Server 1\" } ]");
		Map<String, Object> afterTheSecond = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);

		assertThat(afterTheSecond).as("the run after the second repair")
			.containsEntry("state", "completed")
			.containsEntry("errors", List.of());
		external.server().verify(2, anyRequestedFor(anyUrl()));
		external.server().verify(1, getRequestedFor(urlPathEqualTo("/tickets")));
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/objects"))
			.withRequestBody(equalToJson("{ \"Title\": \"New\", \"Name\": \"Server 1\" }")));
	}

	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflow.toString().replace("https://api.example.com", external.url())));
	}

	private void patch(String workflow, String ifMatch, String patch) {
		assertThat(WorkflowRequests.patch(mvc, owner.sessionJwt(), workflow, ifMatch, patch)).as("the repair")
			.hasStatusOk();
	}

	private @Nullable String lastRunOf(String schedule) {
		Object lastRun = ScheduleRequests.fieldsOf(ScheduleRequests.read(mvc, owner.sessionJwt(), schedule))
			.get("lastRun");
		return lastRun instanceof Map<?, ?> run ? (String) run.get("run") : null;
	}

	/// Without the check at the turn, the first node would send a request before the first stop script.
	private static ObjectNode with2OpenPlaces() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				""");
		nodes.put("script_1", StopScripts.asANode(StopScripts.lastLine("jump")));
		nodes.put("createCI_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/objects",
				  "request": { "body": { "Title": "New", "Name": %s } } }
				""".formatted(StopScripts.inAField(StopScripts.lastLine("xml-response"))));
		return WorkflowFixture.withNodes(nodes);
	}

}
