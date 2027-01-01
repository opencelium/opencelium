package io.opencelium.execution.engine;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.SavedRunAnswer.Delete;
import io.opencelium.execution.engine.SavedRunAnswer.End;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/// Only core knows if a saved run is still open, so the engine does nothing with a saved run before the answer of core. Each
/// run here has an open `GET` request at the crash.
@Timeout(60)
class SavedRunsTest {

	private static final String OTHER_RUN = "5a0b1d38e2c95f70b46d81e32fa9c704";

	private static final String THIRD_RUN = "6b1c2e49f3da6081c57e92f430bad815";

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

	/// A start with a wrong database has other keys, and the next start can have the right ones again.
	@Test
	void savedRunsKeepsTheJobMessageThatDoesNotOpenForTheNextProcessWhenTheRunIsYoungerThan1Day() {
		engine.startUntilTheHeldRequest(aRun().jobMessage());
		Path files = copyOf(dataDirectory);
		try (EngineWithAWorkingFile withOtherKeys = new EngineWithAWorkingFile(files)) {
			withOtherKeys.clock().moveTo(Instant.parse("2030-01-03T01:59:59Z"));
			assertEquals(List.of(), withOtherKeys.savedRuns(), "the saved runs with other keys");
		}

		try (EngineWithAWorkingFile next = engine.nextProcess(files)) {
			assertEquals(Set.of(RUN + " acme"), textsOf(next.savedRuns()));
		}
	}

	/// The file has no time of such a run, and the run sent no request yet.
	@Test
	void savedRunsDeletesTheJobMessageThatDoesNotOpenWhenTheFlowDidNotStartBeforeTheCrash() {
		engine.startUntilTheHeldRequest(aRun().jobMessage());
		Path files = WorkingFileCopy.directlyAfterTheJobMessage(RUN, dataDirectory, copies);

		try (EngineWithAWorkingFile withOtherKeys = new EngineWithAWorkingFile(files)) {
			assertEquals(List.of(), withOtherKeys.savedRuns());
			assertFalse(DataDirectoryFiles.hold(files, RUN), "the run ID in the files");
		}
	}

	/// A run that is not in this list gets its end from its run record. 1 day is over, so a job message that does not open goes
	/// too.
	@ParameterizedTest(name = "{0}")
	@MethodSource("jobMessagesThatAreNotUsable")
	void savedRunsLeavesOutAndDeletesOnlyTheRunWhoseJobMessageIsNotUsableWhenTheFileHas2Runs(
			Function<EngineWithAWorkingFile, byte[]> notUsable) {
		engine.start(aRun().jobMessage(OTHER_RUN, TenantId.of("globex")));
		engine.start(aRun().jobMessage(RUN, TenantId.of("acme")));
		engine.awaitTheRequests(4);
		byte[] jobMessage = notUsable.apply(engine);
		Path files = withTheJobMessage(jobMessage);

		try (EngineWithAWorkingFile next = engine.nextProcess(files)) {
			next.clock().moveTo(Instant.parse("2030-01-03T02:00:00Z"));
			List<SavedRun> saved = next.savedRuns();

			assertEquals(Set.of(OTHER_RUN + " globex"), textsOf(saved));
			assertNull(saved.getFirst().reason(), "the reason of the other run");
			assertFalse(DataDirectoryFiles.hold(files, RUN), "the run ID of the left-out run in the files");
			assertEquals(0, DataDirectoryFiles.partsIn(files, jobMessage),
					"the parts of the job message of the left-out run in the files");
		}
	}

	/// A person can copy a job message into the row of another run. Core signed it, so it opens, but the run would then execute
	/// the workflow of another run or another tenant.
	static Stream<Named<Function<EngineWithAWorkingFile, byte[]>>> jobMessagesThatAreNotUsable() {
		return Stream.of(Named.of("a damaged one", engine -> {
			byte[] damaged = engine.jobMessage();
			damaged[damaged.length / 2] ^= 1;
			return damaged;
		}), Named.of("one for other keys",
				engine -> new SealedJobMessages().seal(aRun(engine).jobMessage(RUN, TenantId.of("acme")))),
				Named.of("one with another format number",
						engine -> engine.sealWithTheFormatNumber(2, aRun(engine).jobMessage(RUN, TenantId.of("acme")))),
				Named.of("the one of another run",
						engine -> engine.seal(aRun(engine).jobMessage(THIRD_RUN, TenantId.of("acme")))),
				Named.of("the one of another tenant",
						engine -> engine.seal(aRun(engine).jobMessage(RUN, TenantId.of("globex")))));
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
		return aRun(engine);
	}

	private static WorkflowFixture aRun(EngineWithAWorkingFile engine) {
		return WorkflowFixture.withOrder(new Step("getTickets_1"), new Step("getCI_1"))
			.withNode("getTickets_1", NodeFixture.getOf(engine.url() + "/tickets"))
			.withNode("getCI_1", NodeFixture.getOf(engine.url() + EngineWithAWorkingFile.HELD_PATH));
	}

	/// The files after a crash, with these bytes in place of the last job message that the engine got.
	private Path withTheJobMessage(byte[] bytes) {
		return WorkingFileCopy.of(dataDirectory, copies).with(bytes, engine.jobMessage()).directory();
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
