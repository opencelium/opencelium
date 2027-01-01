package io.opencelium.execution.engine;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.SavedRunAnswer.Delete;
import io.opencelium.execution.engine.SavedRunAnswer.End;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/// Only core knows if a saved run is still open, so the engine does nothing with a saved run before the answer of core. Each
/// run here has an open `GET` request at the crash.
@Timeout(60)
class SavedRunsTest {

	private static final String OTHER_RUN = "5a0b1d38e2c95f70b46d81e32fa9c704";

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
	void savedRunsGivesEachOpenRunWithItsTenantWhenTheProcessCrashed() {
		engine.startUntilTheHeldRequest(aRun().jobMessage(RUN, TenantId.of("acme")));
		engine.startUntilTheHeldRequest(aRun().jobMessage(OTHER_RUN, TenantId.of("globex")));

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(Set.of(RUN + " acme", OTHER_RUN + " globex"), textsOf(next.savedRuns()));
		}
	}

	/// The last time in the file is the end of the first node, and the longest downtime of the job message is 24 hours.
	@Test
	void savedRunsGivesTheEndOfTheLongestDowntimeAfterTheLastTimeInTheFileWhenTheProcessCrashed() {
		engine.duringTheRequestTo("/tickets", () -> engine.clock().moveTo(Instant.parse("2030-01-02T02:00:05Z")));
		engine.startUntilTheHeldRequest(aRun().jobMessage());

		try (EngineWithAWorkingFile next = afterACrash()) {
			next.clock().moveTo(Instant.parse("2030-01-02T12:00:00Z"));

			assertEquals(List.of(Instant.parse("2030-01-03T02:00:05Z")),
					next.savedRuns().stream().map(SavedRun::longestDowntimeEnd).toList());
		}
	}

	/// The latest start time of the run is 03:00:00.
	@Test
	void savedRunsGivesTheEndOfTheLongestDowntimeAfterTheLatestStartTimeWhenTheFlowDidNotStartBeforeTheCrash() {
		engine.startUntilTheHeldRequest(aRun().jobMessage());

		try (EngineWithAWorkingFile next = engine
			.nextProcess(WorkingFileCopy.directlyAfterTheJobMessage(RUN, dataDirectory, copies))) {
			assertEquals(List.of(Instant.parse("2030-01-03T03:00:00Z")),
					next.savedRuns().stream().map(SavedRun::longestDowntimeEnd).toList());
		}
	}

	/// A process with other keys does not open the saved job message. An operator can still correct its keys in this day.
	@Test
	void savedRunsGives1DayMoreWhenTheSavedJobMessageDoesNotOpen() {
		engine.startUntilTheHeldRequest(aRun().jobMessage());

		try (EngineWithAWorkingFile withOtherKeys = new EngineWithAWorkingFile(copyOf(dataDirectory))) {
			withOtherKeys.clock().moveTo(Instant.parse("2030-01-09T12:00:00Z"));

			assertEquals(List.of(Instant.parse("2030-01-10T12:00:00Z")),
					withOtherKeys.savedRuns().stream().map(SavedRun::longestDowntimeEnd).toList());
		}
	}

	@Test
	void savedRunsGivesNoRunWhenTheRunRecordHadTheEndStateBeforeTheCrash() {
		engine.startUntilTheHeldRequest(aRun().jobMessage());
		engine.letItEnd();
		engine.confirmEnd(RUN);

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(List.of(), next.savedRuns());
		}
	}

	/// The process can crash between the end of a run and the write of its run record. Core then asks for the states again.
	@Test
	void savedRunsGivesTheEndedRunWhenCoreDidNotConfirmItsEnd() {
		engine.startUntilTheHeldRequest(aRun().jobMessage());
		engine.letItEnd();

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(Set.of(RUN + " acme"), textsOf(next.savedRuns()));
		}
	}

	@Test
	void savedRunsSendsNothingAndKeepsTheDataWhenCoreGivesNoAnswer() {
		engine.startUntilTheHeldRequest(aRun().jobMessage());

		Path ofTheWaitingProcess = copyOf(dataDirectory);
		try (EngineWithAWorkingFile waiting = engine.nextProcess(ofTheWaitingProcess)) {
			waiting.savedRuns();

			try (EngineWithAWorkingFile next = waiting.nextProcess(copyOf(ofTheWaitingProcess))) {
				assertEquals(Set.of(RUN + " acme"), textsOf(next.savedRuns()));
			}
			assertEquals(List.of(), waiting.requests(), "the requests without an answer of core");
			assertEquals(List.of(), waiting.reports().steps(), "the reports without an answer of core");
		}
	}

	@Test
	void answerSendsNothingAndReportsNothingAndDeletesTheDataWhenCoreAnswersDelete() {
		engine.startUntilTheHeldRequest(aRun().jobMessage());
		Path ofTheNextProcess = copyOf(dataDirectory);
		assertNotEquals(List.of(), WorkingFileCopy.of(ofTheNextProcess, copies).rows(), "the data after the crash");

		try (EngineWithAWorkingFile next = engine.nextProcess(ofTheNextProcess)) {
			next.answerEachSavedRun(new Delete());

			assertEquals(List.of(), WorkingFileCopy.of(ofTheNextProcess, copies).entriesOf(RUN), "the data of the run");
			assertEquals(List.of(), next.requests(), "the requests");
			assertEquals(List.of(), next.reports().steps(), "the reports of the steps");
			assertEquals(List.of(), next.reports().ended(), "the reports of the end");
		}
	}

	@Test
	void answerDeletesOnlyTheSelectedRunWhenTheFileHas2Runs() {
		engine.startUntilTheHeldRequest(aRun().jobMessage(RUN, TenantId.of("acme")));
		engine.startUntilTheHeldRequest(aRun().jobMessage(OTHER_RUN, TenantId.of("globex")));
		Path ofTheNextProcess = copyOf(dataDirectory);

		try (EngineWithAWorkingFile next = engine.nextProcess(ofTheNextProcess)) {
			next.savedRuns();
			next.answer(RUN, new Delete());

			try (EngineWithAWorkingFile last = next.nextProcess(copyOf(ofTheNextProcess))) {
				assertEquals(Set.of(OTHER_RUN + " globex"), textsOf(last.savedRuns()));
			}
		}
	}

	/// The run record still needs the states that the engine reported only to the earlier process. The open node gets no report
	/// of its end, because core gives each open node of an ended run its error and its state.
	@Test
	void answerGivesTheStatesAndTheEndOfCoreAndSendsNothingWhenCoreAnswersEnd() {
		engine.startUntilTheHeldRequest(aRun().jobMessage());

		try (EngineWithAWorkingFile next = afterACrash()) {
			next.answerEachSavedRun(new End(RunEndState.STOPPED, List.of()));

			assertEquals(new RunEndReport(RUN, RunEndState.STOPPED, List.of(), List.of()), next.awaitTheEnd());
			assertEquals(List.of("run-started getTickets_1 getCI_1", "node-started getTickets_1",
					"node-ended getTickets_1 done 200", "node-started getCI_1"), next.reports().steps());
			assertEquals(List.of(), next.requests(), "the requests");
		}
	}

	/// The run record can lose its write at a second crash, so the data stays until core confirms the end.
	@Test
	void answerKeepsTheDataUntilCoreConfirmsTheEndWhenCoreAnswersEnd() {
		engine.startUntilTheHeldRequest(aRun().jobMessage());
		Path ofTheNextProcess = copyOf(dataDirectory);

		try (EngineWithAWorkingFile next = engine.nextProcess(ofTheNextProcess)) {
			next.answerEachSavedRun(new End(RunEndState.STOPPED, List.of()));
			next.awaitTheEnd();

			assertNotEquals(List.of(), WorkingFileCopy.of(ofTheNextProcess, copies).entriesOf(RUN), "before");
			next.confirmEnd(RUN);
			assertEquals(List.of(), WorkingFileCopy.of(ofTheNextProcess, copies).entriesOf(RUN), "after");
		}
	}

	private WorkflowFixture aRun() {
		return WorkflowFixture.withOrder(new Step("getTickets_1"), new Step("getCI_1"))
			.withNode("getTickets_1", NodeFixture.getOf(engine.url() + "/tickets"))
			.withNode("getCI_1", NodeFixture.getOf(engine.url() + EngineWithAWorkingFile.HELD_PATH));
	}

	private EngineWithAWorkingFile afterACrash() {
		return engine.nextProcess(copyOf(dataDirectory));
	}

	private Path copyOf(Path files) {
		return WorkingFileCopy.of(files, copies).directory();
	}

	private static Set<String> textsOf(List<SavedRun> runs) {
		return runs.stream().map(run -> run.run() + " " + run.tenant().value()).collect(Collectors.toSet());
	}

}
