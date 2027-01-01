package io.opencelium.execution.data;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunStartData;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// A node after the crash must get exactly the value that it gets without a crash. So each test lets 2 processes execute the
/// last node: the first process after its held request, and the next process from the files at this request.
@Timeout(60)
class ExecutionDataContinuationTest {

	@TempDir
	private Path dataDirectory;

	@TempDir
	private Path copies;

	private EngineWithAWorkingFile engine;

	@BeforeEach
	void startTheEngine() {
		engine = new EngineWithAWorkingFile(dataDirectory, FakeRunScriptEngine.returning("{ \"open\": 2 }"));
		engine.externalSystem().stubFor(any(anyUrl()).willReturn(okJson("{}")));
		engine.externalSystem()
			.stubFor(post(urlPathEqualTo("/objects")).willReturn(okJson("""
					{ "id": 9001, "serial": 12345678901234567890.123456789012345678901, "room": null, "title": "Grüße \\"€\\"",
					  "tags": [], "ports": [ { "name": "eth0" }, { "name": "eth1" }, {} ] }""")
				.withHeader("Location", "/objects/9001")));
		engine.externalSystem()
			.stubFor(get(urlPathEqualTo("/text")).willReturn(aResponse().withHeader("Content-Type", "text/plain")
				.withBody("Printer")));
		engine.externalSystem()
			.stubFor(get(urlPathEqualTo("/missing")).willReturn(aResponse().withStatus(404)
				.withHeader("Content-Type", "application/json")
				.withBody("{ \"reason\": \"no room\" }")));
	}

	@AfterEach
	void stopTheEngine() {
		if (engine != null) {
			engine.close();
		}
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesOfAFinishedNode")
	void aNodeAfterTheCrashReadsTheValueOfTheFinishedNodeWhenItNeedsIt(String reference, String expected) {
		assertTheReportOfBothProcesses(aRunWithTheReport(reference), expected);
	}

	static Stream<Arguments> valuesOfAFinishedNode() {
		return Stream.of(arguments("{#createCI_1.rs.body.$.id}", "9001"),
				arguments("{#createCI_1.rs.body.$.serial}", "12345678901234567890.123456789012345678901"),
				arguments("{#createCI_1.rs.body.$.room}", "null"),
				arguments("{#createCI_1.rs.body.$.title}", "\"Grüße \\\"€\\\"\""),
				arguments("{#createCI_1.rs.body.$.tags}", "[]"),
				arguments("{#createCI_1.rs.body.$.ports[*].name}", "[ \"eth0\", \"eth1\" ]"),
				arguments("{#createCI_1.rs.body.$.ports[1]}", "{ \"name\": \"eth1\" }"),
				arguments("{#createCI_1.rs.body.$.unknown?}", "null"),
				arguments("{#createCI_1.rs.header.$.Location}", "\"/objects/9001\""),
				arguments("{#createCI_1.rs.status}", "200"),
				arguments("{#createCI_1.rq.body.$.title}", "\"Ticket 4711\""),
				arguments("{#createCI_1.failed}", "false"),
				arguments("{#getText_1.rs.body}", "\"Printer\""),
				arguments("{#getMissing_1.failed}", "true"),
				arguments("{#getMissing_1.rs.body.$.reason}", "\"no room\""),
				arguments("{#script_1.result.$.open}", "2"),
				arguments("{#skipped_1.rs.body.$.id?}", "null"),
				arguments("{#webhook.body.$.ticket}", "4711"),
				arguments("{#global.limit}", "50"));
	}

	/// A file that saves only the values would give the later node `null` or another reason.
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "{#createCI_1.rs.body.$.unknown}, no-place", "{#getText_1.rs.body.$.id}, not-readable",
			"{#skipped_1.rs.body.$.id}, not-executed" })
	void aNodeAfterTheCrashFailsWithTheSameReasonWhenTheFinishedNodeHasNoSuchValue(String reference, String reason) {
		engine.startUntilTheHeldRequest(aRunWithTheReport(reference).jobMessage());
		Path crash = copyOfTheFiles();

		assertMissingValue(reason, engine.letItEnd());
		try (EngineWithAWorkingFile next = engine.nextProcess(crash)) {
			assertMissingValue(reason, next.continueToTheEnd());
		}
	}

	@Test
	void aNodeAfterTheCrashReadsTheResultsOfAllRoundsInTheirOrderWhenTheLoopEndedBeforeTheCrash() {
		for (int ticket : List.of(7, 8, 9)) {
			engine.externalSystem()
				.stubFor(get(urlPathEqualTo("/tickets/" + ticket))
					.willReturn(okJson("{ \"title\": \"Ticket " + ticket + "\" }")));
		}

		assertTheReportOfBothProcesses(WorkflowFixture
			.withOrder(new Loop("loop_1", List.of(new Step("getTicket_1"))), new Step("getCI_1"),
					new Step("sendReport_1"))
			.withVariable("tickets", List.of(7, 8, 9))
			.withNode("loop_1", "{ \"type\": \"loop\", \"items\": \"{#global.tickets}\", \"concurrency\": 3 }")
			.withNode("getTicket_1", """
					{ "type": "request", "method": "GET", "url": "%s/tickets/:id",
					  "request": { "path": { "id": "{#loop_1.item}" } } }""".formatted(engine.url()))
			.withNode("getCI_1", getOf("/held"))
			.withNode("sendReport_1", reportWith("{#getTicket_1[*].rs.body.$.title}")),
				"[ \"Ticket 7\", \"Ticket 8\", \"Ticket 9\" ]");
	}

	/// The engine keeps the part before the number of the round, and a round after the crash reads another place in it.
	@Test
	void eachRoundAfterTheCrashReadsItsOwnPlaceInTheFinishedNodeWhenThePathHasTheNumberOfTheRound() {
		engine.startUntilTheHeldRequest(WorkflowFixture
			.withOrder(new Step("createCI_1"), new Step("getCI_1"), new Loop("loop_1", List.of(new Step("sendReport_1"))))
			.withNode("createCI_1", postWithATitle())
			.withNode("getCI_1", getOf("/held"))
			.withNode("loop_1", "{ \"type\": \"loop\", \"items\": \"[1, 2]\" }")
			.withNode("sendReport_1", reportWith("{#createCI_1.rs.body.$.ports[{#loop_1.index}].name}"))
			.withStartData(aWebhook())
			.jobMessage());

		try (EngineWithAWorkingFile next = engine.nextProcess(copyOfTheFiles())) {
			assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());
			assertEquals(List.of("{\"value\":\"eth0\"}", "{\"value\":\"eth1\"}"), reports());
		}
	}

	/// The LOOP is open at the crash. The engine saved the element with the list, and not with a node.
	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesOfAnOpenRound")
	void aNodeAfterTheCrashReadsTheValueInItsOpenRoundWhenItNeedsIt(String reference, String expected) {
		engine.externalSystem()
			.stubFor(get(urlPathEqualTo("/elements")).willReturn(okJson("""
					{ "result": [ { "serial": 12345678901234567890.123456789012345678901, "room": null,
					                "title": "Grüße \\"€\\"" } ] }""")));

		assertTheReportOfBothProcesses(WorkflowFixture
			.withOrder(new Step("createCI_1"), new Step("getElements_1"),
					new Loop("loop_1", List.of(new Step("getText_1"), new Step("getCI_1"), new Step("sendReport_1"))))
			.withStartData(aWebhook())
			.withNode("createCI_1", postWithATitle())
			.withNode("getElements_1", getOf("/elements"))
			.withNode("loop_1", "{ \"type\": \"loop\", \"items\": \"{#getElements_1.rs.body.$.result[*]}\" }")
			.withNode("getText_1", getOf("/text"))
			.withNode("getCI_1", getOf("/held"))
			.withNode("sendReport_1", reportWith(reference)), expected);
	}

	static Stream<Arguments> valuesOfAnOpenRound() {
		return Stream.of(
				arguments("{#loop_1.item}", """
						{ "serial": 12345678901234567890.123456789012345678901, "room": null, "title": "Grüße \\"€\\"" }"""),
				arguments("{#loop_1.item.$.serial}", "12345678901234567890.123456789012345678901"),
				arguments("{#loop_1.item.$.room}", "null"),
				arguments("{#loop_1.item.$.unknown?}", "null"),
				arguments("{#loop_1.index}", "0"),
				arguments("{#getText_1.rs.body}", "\"Printer\""),
				arguments("{#createCI_1.rs.body.$.id}", "9001"),
				arguments("{#createCI_1.rs.body.$.ports[{#loop_1.index}].name}", "\"eth0\""));
	}

	/// The crash comes in round 1, so round 0 is from the first process and round 2 from the next one.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "{#getTicket_1[*].rs.body.$.title} | [ \"Ticket 7\", \"Ticket 8\", \"Ticket 9\" ]",
					"{#getTicket_1[0].rs.body.$.title} | \"Ticket 7\"", "{#getTicket_1[1].rs.body.$.title} | \"Ticket 8\"",
					"{#getTicket_1[-1].rs.body.$.title} | \"Ticket 9\"", "{#getTicket_1[*].failed} | [ false, false, false ]",
					"{#getCI_1[*].rs.status} | [ null, 200, null ]" })
	void aNodeAfterTheLoopReadsTheRoundsOfBothProcessesWhenTheLoopWasOpenAtTheCrash(String reference, String expected) {
		for (int ticket : List.of(7, 8, 9)) {
			engine.externalSystem()
				.stubFor(get(urlPathEqualTo("/tickets/" + ticket))
					.willReturn(okJson("{ \"title\": \"Ticket " + ticket + "\" }")));
		}

		assertTheReportOfBothProcesses(WorkflowFixture
			.withOrder(
					new Loop("loop_1",
							List.of(new Step("getTicket_1"), new If("if_1", List.of(new Step("getCI_1")), List.of()))),
					new Step("sendReport_1"))
			.withVariable("tickets", List.of(7, 8, 9))
			.withNode("loop_1", "{ \"type\": \"loop\", \"items\": \"{#global.tickets}\" }")
			.withNode("getTicket_1", """
					{ "type": "request", "method": "GET", "url": "%s/tickets/:id",
					  "request": { "path": { "id": "{#loop_1.item}" } } }""".formatted(engine.url()))
			.withNode("if_1", "{ \"type\": \"if\", \"condition\": \"{#loop_1.item} == 8\" }")
			.withNode("getCI_1", getOf("/held"))
			.withNode("sendReport_1", reportWith(reference)), expected);
	}

	/// The request of `createCI_1` is lost. Its script gives another value in the next process, but the external system possibly
	/// got the first value.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "{#createCI_1.failed} | true", "{#createCI_1.rs.body.$.id?} | null", "{#createCI_1.rs.status?} | null",
					"{#createCI_1.rq.body.$.title} | \"Ticket 4711\"", "{#createCI_1.rq.body.$.key.open} | 2",
					"{#createCI_1.rq.query.$.team} | \"blue\"", "{#createCI_1.rq.header.$.X-Team} | \"green\"" })
	void aNodeAfterTheCrashReadsTheRequestThatWentOutWhenItIsLostAndItsNodeContinues(String reference, String expected) {
		engine.startUntilTheHeldRequest(WorkflowFixture.withOrder(new Step("createCI_1"), new Step("sendReport_1"))
			.withStartData(aWebhook())
			.withNode("createCI_1", """
					{ "type": "request", "method": "POST", "url": "%s/held", "onError": "continue",
					  "request": { "query": { "team": "blue" }, "header": { "X-Team": "green" },
					               "body": { "title": "Ticket {#webhook.body.$.ticket}", "key": %s } } }"""
				.formatted(engine.url(), NodeFixture.scriptOf("return { open: 2 };")))
			.withNode("sendReport_1", reportWith(reference))
			.jobMessage());

		try (EngineWithAWorkingFile next = engine.nextProcess(copyOfTheFiles(),
				FakeRunScriptEngine.returning("{ \"open\": 3 }"))) {
			assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());
			assertEquals(1, reports().size(), "the requests of the last node");
			assertEquals(valueOf("{ \"value\": " + expected + " }"), valueOf(reports().getFirst()));
		}
	}

	/// The name is half of a character of 2 Java characters. In UTF-8 it has no bytes of its own, so a save can change it.
	@Test
	void aNodeAfterTheCrashReadsTheSameTextWhenAnExternalSystemSentHalfOfACharacter() {
		String halfOfACharacter = "{ \"name\": \"\\ud83d\" }";
		engine.externalSystem().stubFor(get(urlPathEqualTo("/names")).willReturn(okJson(halfOfACharacter)));
		engine.externalSystem().stubFor(get(urlPathEqualTo("/held")).willReturn(okJson(halfOfACharacter)));

		assertTheReportOfBothProcesses(WorkflowFixture
			.withOrder(new Step("getName_1"), new Step("getCI_1"), new Step("sendReport_1"))
			.withNode("getName_1", getOf("/names"))
			.withNode("getCI_1", getOf("/held"))
			.withNode("sendReport_1", """
					{ "type": "request", "method": "POST", "url": "%s/reports",
					  "request": { "body": { "value": {
					    "$oc_expr": "{#getName_1.rs.body.$.name} == {#getCI_1.rs.body.$.name}" } } } }"""
				.formatted(engine.url())), "true");
	}

	/// The finished nodes end before the held request, and only the last node reads them.
	private WorkflowFixture aRunWithTheReport(String reference) {
		return WorkflowFixture
			.withOrder(new Step("createCI_1"), new Step("getText_1"), new Step("getMissing_1"), new Script("script_1"),
					new If("if_1", List.of(), List.of(new Step("skipped_1"))), new Step("getCI_1"),
					new Step("sendReport_1"))
			.withVariable("limit", 50)
			.withStartData(aWebhook())
			.withNode("createCI_1", postWithATitle())
			.withNode("getText_1", getOf("/text"))
			.withNode("getMissing_1", """
					{ "type": "request", "method": "GET", "url": "%s/missing", "onError": "continue" }"""
				.formatted(engine.url()))
			.withNode("script_1", "{ \"type\": \"script\", \"code\": \"return { open: 2 };\" }")
			.withNode("skipped_1", getOf("/skipped"))
			.withNode("getCI_1", getOf("/held"))
			.withNode("sendReport_1", reportWith(reference));
	}

	private static RunStartData aWebhook() {
		return new RunStartData(Map.of(), Map.of("Content-Type", List.of("application/json")), "{ \"ticket\": 4711 }");
	}

	private String postWithATitle() {
		return """
				{ "type": "request", "method": "POST", "url": "%s/objects",
				  "request": { "body": { "title": "Ticket {#webhook.body.$.ticket}" } } }""".formatted(engine.url());
	}

	private String reportWith(String value) {
		return """
				{ "type": "request", "method": "POST", "url": "%s/reports", "request": { "body": { "value": "%s" } } }"""
			.formatted(engine.url(), value);
	}

	private String getOf(String path) {
		return NodeFixture.getOf(engine.url() + path);
	}

	private void assertTheReportOfBothProcesses(WorkflowFixture run, String expected) {
		engine.startUntilTheHeldRequest(run.jobMessage());
		Path crash = copyOfTheFiles();

		assertEquals(RunEndState.COMPLETED, engine.letItEnd().state(), "the run without a crash");
		assertEquals(1, reports().size(), "the requests of the last node");
		assertEquals(valueOf("{ \"value\": " + expected + " }"), valueOf(reports().getFirst()));
		engine.externalSystem().resetRequests();
		try (EngineWithAWorkingFile next = engine.nextProcess(crash)) {
			assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state(), "the run after the crash");
			assertEquals(1, reports().size(), "the requests of the last node after the crash");
			assertEquals(valueOf("{ \"value\": " + expected + " }"), valueOf(reports().getFirst()));
		}
	}

	private List<String> reports() {
		return engine.externalSystem()
			.findAll(postRequestedFor(urlPathEqualTo("/reports")))
			.stream()
			.map(LoggedRequest::getBodyAsString)
			.toList();
	}

	private static void assertMissingValue(String reason, RunEndReport end) {
		assertEquals(RunEndState.FAILED, end.state());
		List<ReportedError> ofTheReport = end.errors()
			.stream()
			.filter(error -> "sendReport_1".equals(error.alias()))
			.toList();
		assertEquals(List.of("missing-value " + reason),
				ofTheReport.stream().map(error -> error.code() + " " + error.reason()).toList());
	}

	private Path copyOfTheFiles() {
		return WorkingFileCopy.of(dataDirectory, copies).directory();
	}

}
