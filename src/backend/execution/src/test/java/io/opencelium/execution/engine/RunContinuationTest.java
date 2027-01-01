package io.opencelium.execution.engine;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.SavedRunAnswer.Continue;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.StopPoint;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;

/// The run of these tests sends `GET` requests to `/tickets`, `/held` and `/reports`, in this order. The crash comes while the
/// external system holds its answer to `/held`. All requests of the next process come after this crash.
@Timeout(60)
class RunContinuationTest {

	private static final String TICKETS = "GET /tickets";

	private static final String HELD = "GET /held";

	private static final String REPORTS = "GET /reports";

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

	@Test
	void answerCompletesTheRunWithoutTheFinishedNodeWhenTheProcessCrashedDuringTheNextNode() {
		engine.startUntilTheHeldRequest(aSequence().jobMessage());

		try (EngineWithAWorkingFile next = afterACrash()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(new RunEndReport(RUN, RunEndState.COMPLETED, List.of(), List.of()), end);
			assertEquals(List.of(HELD, REPORTS), next.requests());
		}
	}

	/// Core shows these times, and the run record possibly does not have the last ones of the earlier process.
	@Test
	void answerGivesTheStatesFromBeforeTheCrashWithTheirOwnTimesWhenTheRunContinuesLater() {
		engine.duringTheRequestTo("/tickets", () -> engine.clock().moveTo(Instant.parse("2030-01-02T02:00:05Z")));
		engine.startUntilTheHeldRequest(aSequence().jobMessage());

		try (EngineWithAWorkingFile next = afterACrash()) {
			next.clock().moveTo(Instant.parse("2030-01-02T02:03:00Z"));
			next.continueToTheEnd();

			assertEquals(
					List.of("run-started 2030-01-02T02:00:00Z", "node-started getTickets_1 2030-01-02T02:00:00Z",
							"node-ended getTickets_1 2030-01-02T02:00:05Z"),
					next.reports().times().stream().limit(3).toList());
			assertEquals(
					List.of("node-ended getTickets_1 2030-01-02T02:00:05Z", "node-ended getCI_1 2030-01-02T02:03:00Z",
							"node-ended sendReport_1 2030-01-02T02:03:00Z"),
					next.reports().times().stream().filter(time -> time.startsWith("node-ended")).toList());
		}
	}

	@Test
	void answerExecutesEachNode1TimeWhenTheProcessCrashes2Times() {
		engine.startUntilTheHeldRequest(aSequence().jobMessage());
		Path ofTheSecondProcess = copyOf(dataDirectory);

		try (EngineWithAWorkingFile second = engine.nextProcess(ofTheSecondProcess)) {
			StopPoint report = new StopPoint();
			second.duringTheRequestTo("/reports", report);
			second.answerEachSavedRun(new Continue());
			report.awaitTheThread();

			try (EngineWithAWorkingFile third = second.nextProcess(copyOf(ofTheSecondProcess))) {
				assertEquals(RunEndState.COMPLETED, third.continueToTheEnd().state());

				assertEquals(List.of(TICKETS, HELD), engine.requests(), "the requests of the first process");
				assertEquals(List.of(HELD, REPORTS), second.requests(), "the requests of the second process");
				assertEquals(List.of(REPORTS), third.requests(), "the requests of the third process");
			}
			finally {
				report.letItGoOn();
			}
		}
	}

	/// An OpenCelium user can stop a run that continued, as each other open run.
	@Test
	void stopStopsTheRunBeforeItsNextNodeWhenTheRunContinuedAfterACrash() {
		engine.startUntilTheHeldRequest(aSequence().jobMessage());

		try (EngineWithAWorkingFile next = afterACrash()) {
			StopPoint held = new StopPoint();
			next.duringTheRequestTo("/held", held);
			next.answerEachSavedRun(new Continue());
			held.awaitTheThread();

			next.stop(RUN);
			held.letItGoOn();

			assertEquals(RunEndState.STOPPED, next.awaitTheEnd().state());
			assertEquals(List.of(HELD), next.requests());
		}
	}

	/// The latest start time of the run is 03:00.
	@Test
	void answerFailsTheRunAndSendsNothingWhenItDidNotStartAndItsLatestStartTimeIsOver() {
		engine.startUntilTheHeldRequest(aSequence().jobMessage());

		try (EngineWithAWorkingFile next = engine.nextProcess(directlyAfterTheJobMessage())) {
			next.clock().moveTo(Instant.parse("2030-01-02T03:00:00Z"));
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.FAILED, end.state());
			assertErrors(end.errors(), "null null start-too-late");
			assertEquals(List.of("getCI_1", "getTickets_1", "sendReport_1"), end.nodes().stream().sorted().toList());
			assertEquals(List.of(), next.requests());
		}
	}

	@Test
	void answerStartsTheRunWhenItDidNotStartBeforeTheCrash() {
		engine.startUntilTheHeldRequest(aSequence().jobMessage());

		try (EngineWithAWorkingFile next = engine.nextProcess(directlyAfterTheJobMessage())) {
			assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());
			assertEquals(List.of(TICKETS, HELD, REPORTS), next.requests());
		}
	}

	/// The run started at 02:00, and the next process starts at 03:00, the latest start time of the run.
	@Test
	void answerContinuesTheRunWhenItStartedBeforeTheCrashAndItsLatestStartTimeIsOver() {
		engine.startUntilTheHeldRequest(aSequence().jobMessage());

		try (EngineWithAWorkingFile next = afterACrash()) {
			next.clock().moveTo(Instant.parse("2030-01-02T03:00:00Z"));

			assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());
			assertEquals(List.of(HELD, REPORTS), next.requests());
		}
	}

	/// The second process sends its request 10 hours after the crash, so the downtime does not count.
	@Test
	void answerFailsTheRunWithRunTooLongWhenTheTimesOfBothProcessesTogetherAreLongerThanTheLongestRunTime() {
		engine.startUntilTheHeldRequest(aSequence().withTheLongestRunTime(Duration.ofHours(1)).jobMessage());
		engine.clock().moveTo(Instant.parse("2030-01-02T02:50:00Z"));
		engine.awaitTheUsedRunTime(Duration.ofMinutes(50));

		try (EngineWithAWorkingFile next = afterACrash()) {
			StopPoint held = new StopPoint();
			next.duringTheRequestTo("/held", held);
			next.clock().moveTo(Instant.parse("2030-01-02T12:50:00Z"));
			next.answerEachSavedRun(new Continue());
			held.awaitTheThread();
			next.clock().moveTo(Instant.parse("2030-01-02T13:01:00Z"));
			held.letItGoOn();

			RunEndReport end = next.awaitTheEnd();
			assertEquals(RunEndState.FAILED, end.state());
			assertErrors(end.errors(), "null null run-too-long");
			assertEquals(List.of(HELD), next.requests());
		}
	}

	/// The crash came before the write of the end state in the run record.
	@Test
	void answerGivesTheEndAgainAndSendsNothingWhenTheRunWasCompletedBeforeTheCrash() {
		engine.startUntilTheHeldRequest(aSequence().jobMessage());
		engine.letItEnd();

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(new RunEndReport(RUN, RunEndState.COMPLETED, List.of(), List.of()), next.continueToTheEnd());
			assertEquals(List.of(), next.requests());
		}
	}

	@Test
	void answerGivesTheErrorAgainAndSendsNothingWhenTheRunFailedBeforeTheCrash() {
		engine.externalSystem().stubFor(get(urlPathEqualTo("/held")).willReturn(notFound()));
		engine.startUntilTheHeldRequest(aSequence().jobMessage());
		List<ReportedError> errors = engine.letItEnd().errors();
		assertErrors(errors, "getCI_1 /draft/nodes/getCI_1 status-code");

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(new RunEndReport(RUN, RunEndState.FAILED, errors, List.of()), next.continueToTheEnd());
			assertEquals(List.of(), next.requests());
		}
	}

	@Test
	void answerCompletesTheRunWithTheErrorOfTheNodeThatContinuedWhenItFailedBeforeTheCrash() {
		engine.externalSystem().stubFor(get(urlPathEqualTo("/tickets")).willReturn(notFound()));
		engine.startUntilTheHeldRequest(aSequence()
			.withNode("getTickets_1", """
					{ "type": "request", "method": "GET", "url": "%s/tickets", "onError": "continue" }"""
				.formatted(engine.url()))
			.jobMessage());

		try (EngineWithAWorkingFile next = afterACrash()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.COMPLETED, end.state());
			assertEquals(List.of(), end.errors());
			assertErrors(end.acceptedErrors(), "getTickets_1 /draft/nodes/getTickets_1 status-code");
			assertEquals(404, end.acceptedErrors().getFirst().statusCode());
			assertEquals(List.of(HELD, REPORTS), next.requests());
		}
	}

	private WorkflowFixture aSequence() {
		return WorkflowFixture.withOrder(new Step("getTickets_1"), new Step("getCI_1"), new Step("sendReport_1"))
			.withNode("getTickets_1", NodeFixture.getOf(engine.url() + "/tickets"))
			.withNode("getCI_1", NodeFixture.getOf(engine.url() + "/held"))
			.withNode("sendReport_1", NodeFixture.getOf(engine.url() + "/reports"));
	}

	private EngineWithAWorkingFile afterACrash() {
		return engine.nextProcess(copyOf(dataDirectory));
	}

	private Path directlyAfterTheJobMessage() {
		return WorkingFileCopy.directlyAfterTheJobMessage(RUN, dataDirectory, copies);
	}

	private Path copyOf(Path files) {
		return WorkingFileCopy.of(files, copies).directory();
	}

}
