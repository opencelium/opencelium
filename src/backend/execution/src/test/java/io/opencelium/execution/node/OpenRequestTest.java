package io.opencelium.execution.node;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.SavedRunAnswer.Continue;
import io.opencelium.execution.engine.SavedRunAnswer.End;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.StopPoint;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.unauthorized;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.aConnector;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The process ends during the request of a node. After a crash, nobody knows if the external system did the work, and a second
/// `POST` can make a second object. Each test of a crash copies the files while the external system has the request, so a
/// request that the file does not have yet at this moment would go out 2 times.
@Timeout(60)
class OpenRequestTest {

	private static final Pagination BY_PAGE = new Pagination("page", "page", null, null, null, "body.$.items", null,
			null);

	private static final String RETRY = "\"retry\": { \"maxAttempts\": 3, \"delaySeconds\": 1 }";

	private static final String PASSWORD = "Password-" + UUID.randomUUID();

	@TempDir
	private Path dataDirectory;

	@TempDir
	private Path copies;

	private EngineWithAWorkingFile engine;

	@BeforeEach
	void startTheEngine() {
		engine = new EngineWithAWorkingFile(dataDirectory);
		engine.externalSystem().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 7 }")));
	}

	@AfterEach
	void stopTheEngine() {
		if (engine != null) {
			engine.close();
		}
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "POST", "PUT", "PATCH", "DELETE", "HEAD" })
	void theRunFailsWithRequestLostAndSendsNothingWhenAnotherRequestThanAGetWasOpenAtTheCrash(String method) {
		engine.startUntilTheHeldRequest(twoNodes(method, "/held"));
		assertEquals(List.of(method + " /held"), engine.requests(), "the request before the crash");

		try (EngineWithAWorkingFile next = theNextProcess()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.FAILED, end.state());
			assertErrors(end.errors(), "createCI_1 /draft/nodes/createCI_1 request-lost");
			String message = end.errors().getFirst().message();
			assertTrue(message.contains("external system") && message.contains("possibly"), message);
			assertEquals(List.of("run-started createCI_1 sendReport_1", "node-started createCI_1",
					"node-ended createCI_1 failed null"), next.reports().steps());
			assertEquals(List.of(), next.requests());
		}
	}

	@Test
	void theNextEntryStartsAndTheNodeShowsFailedWhenAPostWithAContinueWasOpenAtTheCrash() {
		engine.startUntilTheHeldRequest(aPostWith("\"onError\": \"continue\""));

		try (EngineWithAWorkingFile next = theNextProcess()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.COMPLETED, end.state());
			assertEquals(List.of(), end.errors());
			assertErrors(end.acceptedErrors(), "createCI_1 /draft/nodes/createCI_1 request-lost");
			String message = end.acceptedErrors().getFirst().message();
			assertTrue(message.contains("external system") && message.contains("possibly"), message);
			assertEquals(List.of("run-started createCI_1 sendReport_1", "node-started createCI_1",
					"node-ended createCI_1 failed null", "node-started sendReport_1", "node-ended sendReport_1 done 200"),
					next.reports().steps());
			assertEquals(List.of("GET /reports"), next.requests());
		}
	}

	/// The second process ended the node with the lost request, and it crashed during the next one.
	@Test
	void theNodeKeepsItsErrorAndItsEndTimeAndItsValuesWhenTheProcessCrashesAgainAfterTheLostRequestOfAContinue() {
		engine.startUntilTheHeldRequest(WorkflowFixture.withOrder(new Step("createCI_1"), new Step("sendReport_1"))
			.withNode("createCI_1", """
					{ "type": "request", "method": "POST", "url": "%s/held", "onError": "continue",
					  "request": { "body": { "title": "Printer" } } }""".formatted(engine.url()))
			.withNode("sendReport_1", """
					{ "type": "request", "method": "GET", "url": "%s/reports",
					  "request": { "query": { "title": "{#createCI_1.rq.body.$.title}", "failed": "{#createCI_1.failed}" } } }"""
				.formatted(engine.url()))
			.jobMessage());

		try (EngineWithAWorkingFile third = engine.nextProcess(crashOfTheSecondProcessDuringTheReport())) {
			third.clock().moveTo(Instant.parse("2030-01-02T02:10:00Z"));
			RunEndReport end = third.continueToTheEnd();

			assertEquals(RunEndState.COMPLETED, end.state());
			assertErrors(end.acceptedErrors(), "createCI_1 /draft/nodes/createCI_1 request-lost");
			assertEquals(List.of("GET /reports?title=Printer&failed=true"), third.requests());
			assertEquals(List.of("node-ended createCI_1 2030-01-02T02:01:00Z"),
					third.reports().times().stream().filter(time -> time.startsWith("node-ended createCI_1")).toList());
		}
	}

	@Test
	void theStoppedRunHasTheLostRequestWhenTheProcessCrashesAgainAfterTheLostRequestOfAContinue() {
		engine.startUntilTheHeldRequest(aPostWith("\"onError\": \"continue\""));

		try (EngineWithAWorkingFile third = engine.nextProcess(crashOfTheSecondProcessDuringTheReport())) {
			third.answerEachSavedRun(new End(RunEndState.STOPPED, List.of()));
			RunEndReport end = third.awaitTheEnd();

			assertEquals(RunEndState.STOPPED, end.state());
			assertErrors(end.acceptedErrors(), "createCI_1 /draft/nodes/createCI_1 request-lost");
			assertEquals(List.of("run-started createCI_1 sendReport_1", "node-started createCI_1",
					"node-ended createCI_1 failed null", "node-started sendReport_1"), third.reports().steps());
		}
	}

	/// The second process failed the run at the restore, and it crashed before core confirmed the end.
	@Test
	void theFailedRunKeepsTheEndTimeOfTheLostRequestWhenTheProcessCrashesAgainBeforeTheConfirmation() {
		engine.startUntilTheHeldRequest(aPostWith("\"onError\": \"stop\""));
		Path files = WorkingFileCopy.of(dataDirectory, copies).directory();

		try (EngineWithAWorkingFile second = engine.nextProcess(files)) {
			second.clock().moveTo(Instant.parse("2030-01-02T02:01:00Z"));
			second.continueToTheEnd();
			try (EngineWithAWorkingFile third = engine.nextProcess(WorkingFileCopy.of(files, copies).directory())) {
				third.clock().moveTo(Instant.parse("2030-01-02T02:10:00Z"));
				RunEndReport end = third.continueToTheEnd();

				assertEquals(RunEndState.FAILED, end.state());
				assertErrors(end.errors(), "createCI_1 /draft/nodes/createCI_1 request-lost");
				assertEquals(List.of(), third.requests());
				assertEquals(List.of("node-ended createCI_1 2030-01-02T02:01:00Z"), third.reports()
					.times()
					.stream()
					.filter(time -> time.startsWith("node-ended createCI_1"))
					.toList());
			}
		}
	}

	/// With both fields, `onError` applies only after the last try.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { RETRY, RETRY + ", \"onError\": \"continue\"" })
	void theNodeSendsItsRequestAgainWhenAPostWithARepeatWasOpenAtTheCrash(String fields) {
		engine.startUntilTheHeldRequest(aPostWith(fields));

		try (EngineWithAWorkingFile next = theNextProcess()) {
			assertEquals(new RunEndReport(RUN, RunEndState.COMPLETED, List.of(), List.of()), next.continueToTheEnd());
			assertEquals(1, next.reports().endOf("createCI_1").repeats(), "the repeats");
			assertEquals(List.of("POST /held", "GET /reports"), next.requests());
		}
	}

	@Test
	void theNodeSendsItsRequestAgainWhenAGetWasOpenAtTheCrash() {
		engine.startUntilTheHeldRequest(twoNodes("GET", "/held"));

		try (EngineWithAWorkingFile next = theNextProcess()) {
			assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());
			assertEquals(List.of("GET /held", "GET /reports"), next.requests());
		}
	}

	/// The crash comes directly before the request goes out, so the external system never got it.
	@Test
	void theNodeSendsItsPostWhenTheCrashCameBeforeTheRequest() {
		StopPoint beforeTheRequest = new StopPoint();
		engine.reports().atTheStartOfTheNode("createCI_1", beforeTheRequest);
		engine.start(twoNodes("POST", "/objects"));
		beforeTheRequest.awaitTheThread();

		try (EngineWithAWorkingFile next = theNextProcess()) {
			assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());
			assertEquals(List.of("POST /objects", "GET /reports"), next.requests());
		}
		finally {
			beforeTheRequest.letItGoOn();
		}
	}

	/// The login is a `POST` too, but it makes no object, and the request of the node did not go out.
	@Test
	void theNodeSendsItsLoginAndItsPostWhenItsLoginWasOpenAtTheCrash() {
		StopPoint login = startUntilTheLoginOfAPost();

		try (EngineWithAWorkingFile next = theNextProcess()) {
			assertExecutesThePostFromItsLogin(next);
		}
		finally {
			login.letItGoOn();
		}
	}

	/// The login ends while the process waits for it, and the stop then ends the node before its own request.
	@Test
	void theNodeSendsItsLoginAndItsPostWhenThePlannedStopCameDuringItsLogin() throws Exception {
		StopPoint login = startUntilTheLoginOfAPost();

		stopAsPlannedDuring(login);

		assertEquals(List.of("POST /login"), engine.requests(), "the requests before the end of the process");
		try (EngineWithAWorkingFile next = theNextProcess()) {
			assertExecutesThePostFromItsLogin(next);
		}
	}

	/// The external system refused the first `POST`, so no request of the node is open during the login after it.
	@Test
	void theNodeSendsItsPostAgainWhenTheLoginAfterA401WasOpenAtTheCrash() {
		StopPoint login = startUntilTheLoginAfterA401();

		try (EngineWithAWorkingFile next = theNextProcess()) {
			assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());
			assertEquals(List.of("POST /login", "POST /objects"), next.requests());
		}
		finally {
			login.letItGoOn();
		}
	}

	@Test
	void theNodeSendsItsPostAgainWhenThePlannedStopCameDuringTheLoginAfterA401() throws Exception {
		StopPoint login = startUntilTheLoginAfterA401();

		stopAsPlannedDuring(login);

		try (EngineWithAWorkingFile next = theNextProcess()) {
			assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());
			assertEquals(List.of("POST /login", "POST /objects"), next.requests());
		}
	}

	/// The file has no token, so the nodes after the crash need a new one, although the connector keeps it for 1 hour.
	@Test
	void theNextNodeSendsTheLoginAgainWhenAnEarlierNodeHadTheTokenBeforeTheCrash() {
		engine.externalSystem()
			.stubFor(post(urlPathEqualTo("/login")).withHeader("X-Password", equalTo(PASSWORD))
				.willReturn(okJson("{ \"token\": \"Token-4711\" }")));
		NodeConnectorFixture connector = aConnector(engine.url()).withLifetime("token", 3_600);
		String withTheToken = """
				"request": { "header": { "Authorization": "{bearer}" } }""";
		engine.startUntilTheHeldRequest(WorkflowFixture.withOrder(new Step("getTickets_1"), new Step("getCI_1"))
			.withNode("getTickets_1", NodeFixture.operationOf("GET", "{url}/tickets", withTheToken))
			.withNode("getCI_1", NodeFixture.operationOf("GET", "{url}/held", withTheToken))
			.withConnector("tickets", engine.withThePassword(connector, PASSWORD))
			.withOperation("getTickets_1", connector.operation())
			.withOperation("getCI_1", connector.operation())
			.jobMessage());
		assertEquals(List.of("POST /login", "GET /tickets", "GET /held"), engine.requests());

		try (EngineWithAWorkingFile next = theNextProcess()) {
			assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());
			assertEquals(List.of("POST /login", "GET /held"), next.requests());
		}
	}

	/// The engine saves no page, so the later node gets the elements of each page 1 time only from a full new list.
	@Test
	void theNodeSendsItsListFromTheFirstPageWhenTheSecondPageOfAGetWasOpenAtTheCrash() {
		StopPoint secondPage = startTheListUntilItsPage(2, "GET");

		try (EngineWithAWorkingFile next = theNextProcess()) {
			assertExecutesTheListFromItsFirstPage(next);
		}
		finally {
			secondPage.letItGoOn();
		}
	}

	/// The first page ends while the process waits for it, and the stop then ends the node before the second page.
	@Test
	void theNodeSendsItsListFromTheFirstPageWhenThePlannedStopCameDuringTheFirstPage() throws Exception {
		StopPoint firstPage = startTheListUntilItsPage(1, "GET");

		stopAsPlannedDuring(firstPage);

		assertEquals(List.of("GET /items?page=1"), engine.requests(), "the requests before the end of the process");
		try (EngineWithAWorkingFile next = theNextProcess()) {
			assertExecutesTheListFromItsFirstPage(next);
		}
	}

	@Test
	void theRunFailsWithRequestLostAndSendsNothingWhenTheSecondPageOfAPostWasOpenAtTheCrash() {
		StopPoint secondPage = startTheListUntilItsPage(2, "POST");

		try (EngineWithAWorkingFile next = theNextProcess()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.FAILED, end.state());
			assertErrors(end.errors(), "getItems_1 /draft/nodes/getItems_1 request-lost");
			assertEquals(List.of(), next.requests());
		}
		finally {
			secondPage.letItGoOn();
		}
	}

	/// The later node has no list, because the first page is only a part of it.
	@Test
	void theNextEntryStartsWithoutTheFirstPageWhenTheSecondPageOfAPostWithAContinueWasOpenAtTheCrash() {
		StopPoint secondPage = startTheListUntilItsPage(2, "POST", "\"onError\": \"continue\",",
				"{ \"items\": \"{#getItems_1.rs.body.$.items?}\" }");

		try (EngineWithAWorkingFile next = theNextProcess()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.COMPLETED, end.state());
			assertErrors(end.acceptedErrors(), "getItems_1 /draft/nodes/getItems_1 request-lost");
			assertEquals(List.of("POST /reports"), next.requests());
			engine.externalSystem()
				.verify(1, postRequestedFor(urlPathEqualTo("/reports"))
					.withRequestBody(equalToJson("{ \"items\": null }")));
		}
		finally {
			secondPage.letItGoOn();
		}
	}

	/// The external system answers the open request in the 30 seconds for which the process waits.
	private void stopAsPlannedDuring(StopPoint openRequest) throws Exception {
		RunningCall<Object> stopping = engine.startThePlannedStop().untilItWaitsOrEnds();
		openRequest.letItGoOn();
		stopping.result();
		assertEquals(List.of(), engine.reports().ended(), "the reports of an end");
	}

	/// The first node needs the token of the login for its `POST`, and the second node sends a value of the response to it.
	private StopPoint startUntilTheLoginOfAPost() {
		StopPoint login = new StopPoint();
		engine.duringTheRequestTo("/login", login);
		engine.externalSystem()
			.stubFor(post(urlPathEqualTo("/login")).withHeader("X-Password", equalTo(PASSWORD))
				.willReturn(okJson("{ \"token\": \"Token-4711\" }")));
		engine.start(WorkflowFixture.withOrder(new Step("createCI_1"), new Step("sendReport_1"))
			.withNode("createCI_1", NodeFixture.operationOf("POST", "{url}/objects", """
					"request": { "header": { "Authorization": "{bearer}" } }"""))
			.withNode("sendReport_1", """
					{ "type": "request", "method": "GET", "url": "%s/reports",
					  "request": { "query": { "id": "{#createCI_1.rs.body.$.id}" } } }""".formatted(engine.url()))
			.withConnector("tickets", engine.withThePassword(aConnector(engine.url()), PASSWORD))
			.withOperation("createCI_1", aConnector(engine.url()).operation())
			.jobMessage());
		login.awaitTheThread();
		return login;
	}

	/// The first node gets the token, and the external system refuses it for the first `POST` of the second node.
	private StopPoint startUntilTheLoginAfterA401() {
		engine.externalSystem()
			.stubFor(post(urlPathEqualTo("/login")).withHeader("X-Password", equalTo(PASSWORD))
				.willReturn(okJson("{ \"token\": \"Token-4711\" }")));
		engine.externalSystem()
			.stubFor(post(urlPathEqualTo("/objects")).inScenario("the token")
				.whenScenarioStateIs(Scenario.STARTED)
				.willSetStateTo("refused")
				.willReturn(unauthorized()));
		StopPoint login = new StopPoint();
		engine.duringTheRequestTo("/login", () -> {
			if (engine.requests().size() > 1) {
				login.run();
			}
		});
		NodeConnectorFixture connector = aConnector(engine.url()).withLifetime("token", 3_600);
		String withTheToken = """
				"request": { "header": { "Authorization": "{bearer}" } }""";
		engine.start(WorkflowFixture.withOrder(new Step("getTickets_1"), new Step("createCI_1"))
			.withNode("getTickets_1", NodeFixture.operationOf("GET", "{url}/tickets", withTheToken))
			.withNode("createCI_1", NodeFixture.operationOf("POST", "{url}/objects", withTheToken))
			.withConnector("tickets", engine.withThePassword(connector, PASSWORD))
			.withOperation("getTickets_1", connector.operation())
			.withOperation("createCI_1", connector.operation())
			.jobMessage());
		login.awaitTheThread();
		assertEquals(List.of("POST /login", "GET /tickets", "POST /objects", "POST /login"), engine.requests(),
				"the requests until the second login");
		return login;
	}

	private void assertExecutesThePostFromItsLogin(EngineWithAWorkingFile next) {
		assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());
		assertEquals(List.of("POST /login", "POST /objects", "GET /reports?id=7"), next.requests());
		engine.externalSystem()
			.verify(1, postRequestedFor(urlPathEqualTo("/objects")).withHeader("Authorization",
					equalTo("Bearer Token-4711")));
	}

	/// The first page has 2 elements, the second one has 1, and the third one is empty.
	private StopPoint startTheListUntilItsPage(int number, String method) {
		return startTheListUntilItsPage(number, method, "", "\"{#getItems_1.rs.body.$.items}\"");
	}

	private StopPoint startTheListUntilItsPage(int number, String method, String fields, String report) {
		Map<String, String> pages = Map.of("1", "[ 1, 2 ]", "2", "[ 3 ]", "3", "[]");
		pages.forEach((page, items) -> engine.externalSystem()
			.stubFor(any(urlPathEqualTo("/items")).withQueryParam("page", equalTo(page))
				.willReturn(okJson("{ \"items\": " + items + " }"))));
		StopPoint openPage = new StopPoint();
		engine.duringTheRequestTo("/items", () -> {
			if (engine.requests().size() == number) {
				openPage.run();
			}
		});
		NodeConnectorFixture connector = aConnector(engine.url()).withPagination(BY_PAGE);
		engine.start(WorkflowFixture.withOrder(new Step("getItems_1"), new Step("sendReport_1"))
			.withNode("getItems_1", NodeFixture.operationOf(method, "{url}/items", fields + """
					 "request": { "query": { "page": 1 } }"""))
			.withNode("sendReport_1", """
					{ "type": "request", "method": "POST", "url": "%s/reports",
					  "request": { "body": %s } }""".formatted(engine.url(), report))
			.withConnector("tickets", engine.withThePassword(connector, PASSWORD))
			.withOperation("getItems_1", connector.operation())
			.jobMessage());
		openPage.awaitTheThread();
		assertEquals(IntStream.rangeClosed(1, number).mapToObj(page -> method + " /items?page=" + page).toList(),
				engine.requests(), "the requests until the open page");
		return openPage;
	}

	private void assertExecutesTheListFromItsFirstPage(EngineWithAWorkingFile next) {
		assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());
		assertEquals(List.of("GET /items?page=1", "GET /items?page=2", "GET /items?page=3", "POST /reports"),
				next.requests());
		List<LoggedRequest> reports = engine.externalSystem()
			.findAll(postRequestedFor(urlPathEqualTo("/reports")).withRequestBody(equalToJson("[ 1, 2, 3 ]")));
		assertEquals(1, reports.size(), "the reports with each element 1 time");
	}

	private JobMessage aPostWith(String fields) {
		return WorkflowFixture.withOrder(new Step("createCI_1"), new Step("sendReport_1"))
			.withNode("createCI_1", """
					{ "type": "request", "method": "POST", "url": "%s/held", %s }""".formatted(engine.url(), fields))
			.withNode("sendReport_1", NodeFixture.getOf(engine.url() + "/reports"))
			.jobMessage();
	}

	private JobMessage twoNodes(String method, String path) {
		return WorkflowFixture.withOrder(new Step("createCI_1"), new Step("sendReport_1"))
			.withNode("createCI_1", """
					{ "type": "request", "method": "%s", "url": "%s%s" }""".formatted(method, engine.url(), path))
			.withNode("sendReport_1", NodeFixture.getOf(engine.url() + "/reports"))
			.jobMessage();
	}

	/// Gives the files of this crash, which comes 1 minute after the start of the first process.
	private Path crashOfTheSecondProcessDuringTheReport() {
		Path files = WorkingFileCopy.of(dataDirectory, copies).directory();
		StopPoint report = new StopPoint();
		try (EngineWithAWorkingFile second = engine.nextProcess(files)) {
			second.duringTheRequestTo("/reports", report);
			second.clock().moveTo(Instant.parse("2030-01-02T02:01:00Z"));
			second.answerEachSavedRun(new Continue());
			report.awaitTheThread();
			Path ofTheCrash = WorkingFileCopy.of(files, copies).directory();
			report.letItGoOn();
			second.awaitTheEnd();
			return ofTheCrash;
		}
		finally {
			report.letItGoOn();
		}
	}

	private EngineWithAWorkingFile theNextProcess() {
		return engine.nextProcess(WorkingFileCopy.of(dataDirectory, copies).directory());
	}

}
