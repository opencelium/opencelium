package io.opencelium.execution.engine;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.SavedRunAnswer.Continue;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.StopPoint;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// A run can be the cause of the crash of its process, and it would then crash each later process too. So the working file
/// counts the crashes of each open run. Each run here has an open `GET` request at the end of its process. The external system
/// holds the request of the first process until the end of the test.
@Timeout(60)
class CrashMarkTest {

	private static final String OTHER_RUN = "5a0b1d38e2c95f70b46d81e32fa9c704";

	private static final String OTHER_PATH = "/reports";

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
	void savedRunsGivesTooManyCrashesOnlyAfterTheThirdCrashWhenTheJobMessagePermits3() {
		engine.startUntilTheHeldRequest(aRunWithTheLimit(3));

		Path afterTheFirst = copyOf(dataDirectory);
		assertCanContinue(afterTheFirst);
		Path afterTheSecond = afterACrashDuringTheNextProcess(afterTheFirst);
		assertCanContinue(afterTheSecond);
		Path afterTheThird = afterACrashDuringTheNextProcess(afterTheSecond);

		ReportedError reason = reasonsIn(afterTheThird).get(RUN);
		assertHasTooManyCrashes(reason);
		assertTrue(reason.message().contains("another run"), reason.message());
	}

	@Test
	void savedRunsCountsNoCrashForAPlannedStopWhenTheRunContinuesAfterIt() {
		engine.startUntilTheHeldRequest(aRunWithTheLimit(2));
		Path afterTheStop = duringTheNextProcess(copyOf(dataDirectory), CrashMarkTest::stopAsPlannedAfter30Seconds);
		assertCanContinue(afterTheStop);

		Path afterTheSecondCrash = afterACrashDuringTheNextProcess(afterTheStop);

		assertHasTooManyCrashes(reasonsIn(afterTheSecondCrash).get(RUN));
	}

	/// The host can end the process before the 30 seconds of the planned stop are over.
	@Test
	void savedRunsCountsNoCrashWhenTheProcessEndsDuringItsPlannedStop() throws Exception {
		engine.startUntilTheHeldRequest(aRunWithTheLimit(1));
		assertWaitsForTheOpenRequest(engine.startThePlannedStop());
		Path afterTheStop = copyOf(dataDirectory);
		assertCanContinue(afterTheStop);

		Path afterTheCrash = afterACrashDuringTheNextProcess(afterTheStop);

		assertHasTooManyCrashes(reasonsIn(afterTheCrash).get(RUN));
	}

	/// For example a start without a database or with a wrong master key. Core then closes the working file without a planned
	/// stop.
	@Test
	void savedRunsCountsNoCrashForAStartThatFailsBeforeItReadsTheSavedRunsWhenTheRunIsSaved() {
		engine.startUntilTheHeldRequest(aRunWithTheLimit(2));
		Path files = copyOf(dataDirectory);
		engine.nextProcess(files).close();
		assertCanContinue(files);

		Path afterTheSecondCrash = afterACrashDuringTheNextProcess(files);

		assertHasTooManyCrashes(reasonsIn(afterTheSecondCrash).get(RUN));
	}

	/// The start fails at a later step, after the process read the saved runs. Core then makes the planned stop.
	@Test
	void savedRunsCountsNoCrashForAStartThatCoreStopsItselfWhenTheRunIsSaved() throws Exception {
		engine.startUntilTheHeldRequest(aRunWithTheLimit(2));
		Path files = copyOf(dataDirectory);
		try (EngineWithAWorkingFile stopped = engine.nextProcess(files)) {
			stopped.savedRuns();
			stopped.startThePlannedStop().result();
		}
		assertCanContinue(files);

		Path afterTheSecondCrash = afterACrashDuringTheNextProcess(files);

		assertHasTooManyCrashes(reasonsIn(afterTheSecondCrash).get(RUN));
	}

	/// The run is open also in a process that waits for the answer of core.
	@Test
	void savedRunsCountsTheCrashOfAProcessWithoutAnAnswerOfCoreWhenTheRunIsSaved() {
		engine.startUntilTheHeldRequest(aRunWithTheLimit(2));
		Path files = copyOf(dataDirectory);
		Path afterTheSecondCrash;
		try (EngineWithAWorkingFile waiting = engine.nextProcess(files)) {
			assertNull(waiting.savedRuns().getFirst().reason(), "the reason after the first crash");
			afterTheSecondCrash = copyOf(files);
		}

		assertHasTooManyCrashes(reasonsIn(afterTheSecondCrash).get(RUN));
	}

	/// The second run starts after the first crash. Each limit is the one of the turn of its run.
	@Test
	void savedRunsGivesTooManyCrashesOnlyForTheRunThatWasOpenDuringAllOfThemWhenTheFileHas2Runs() {
		engine.startUntilTheHeldRequest(aRunWithTheLimit(2));

		Path afterTheSecondCrash = duringTheNextProcess(copyOf(dataDirectory),
				process -> startTheOtherRunUntilItsRequest(process, 2));

		Map<String, ReportedError> reasons = reasonsIn(afterTheSecondCrash);
		assertHasTooManyCrashes(reasons.get(RUN));
		assertNull(reasons.get(OTHER_RUN), "the reason of the run with 1 crash");
	}

	@Test
	void savedRunsUsesTheLimitOfEachRunWhen2RunsWereOpenDuring1Crash() {
		engine.start(aRun(RUN, EngineWithAWorkingFile.HELD_PATH, 1));
		engine.start(aRun(OTHER_RUN, EngineWithAWorkingFile.HELD_PATH, 2));
		engine.awaitTheRequests(2);

		Map<String, ReportedError> reasons = reasonsIn(copyOf(dataDirectory));

		assertHasTooManyCrashes(reasons.get(RUN));
		assertNull(reasons.get(OTHER_RUN), "the reason of the run that permits 2 crashes");
	}

	/// For example a start with a wrong database: this process only keeps the run for a later one.
	@Test
	void savedRunsCountsNoCrashOfAProcessWithOtherKeysWhenTheRunIsSaved() {
		engine.startUntilTheHeldRequest(aRunWithTheLimit(2));
		Path files = copyOf(dataDirectory);
		Path afterTheCrash;
		try (EngineWithAWorkingFile withOtherKeys = new EngineWithAWorkingFile(files)) {
			withOtherKeys.savedRuns();
			afterTheCrash = copyOf(files);
		}
		assertCanContinue(afterTheCrash);

		Path afterTheSecondCrash = afterACrashDuringTheNextProcess(afterTheCrash);

		assertHasTooManyCrashes(reasonsIn(afterTheSecondCrash).get(RUN));
	}

	private JobMessage aRunWithTheLimit(int maxCrashes) {
		return aRun(RUN, EngineWithAWorkingFile.HELD_PATH, maxCrashes);
	}

	private JobMessage aRun(String run, String path, int maxCrashes) {
		return WorkflowFixture.withOrder(new Step("getCI_1"))
			.withNode("getCI_1", NodeFixture.getOf(engine.url() + path))
			.withLimits(new RunLimits(20, 5, 1000, 500, 5, 10_000, 5, 128, 24, maxCrashes))
			.jobMessage(run, TenantId.of("acme"));
	}

	private void startTheOtherRunUntilItsRequest(EngineWithAWorkingFile process, int maxCrashes) {
		process.start(aRun(OTHER_RUN, OTHER_PATH, maxCrashes));
		process.awaitTheRequests(2);
	}

	private static void stopAsPlannedAfter30Seconds(EngineWithAWorkingFile process) {
		RunningCall<Object> stop = process.startThePlannedStop();
		try {
			assertWaitsForTheOpenRequest(stop);
			process.clock().moveTo(process.clock().instant().plusSeconds(30));
			stop.result();
		}
		catch (Exception failure) {
			throw new AssertionError("The planned stop failed.", failure);
		}
	}

	/// The stop also waits for its own writes, for some milliseconds.
	private static void assertWaitsForTheOpenRequest(RunningCall<Object> stop) throws InterruptedException {
		assertTrue(stop.staysOpenFor(Duration.ofMillis(500)), "the planned stop waits for the open request");
	}

	private Path afterACrashDuringTheNextProcess(Path files) {
		return duringTheNextProcess(files, _ -> {
		});
	}

	/// The process continues the run until its request and then does the work. Gives the files as the process leaves them when
	/// it crashes directly after the work.
	private Path duringTheNextProcess(Path files, Consumer<EngineWithAWorkingFile> work) {
		StopPoint request = new StopPoint();
		StopPoint ofTheOtherRun = new StopPoint();
		Path ofTheProcess = copyOf(files);
		try (EngineWithAWorkingFile process = engine.nextProcess(ofTheProcess)) {
			process.duringTheRequestTo(EngineWithAWorkingFile.HELD_PATH, request);
			process.duringTheRequestTo(OTHER_PATH, ofTheOtherRun);
			process.answerEachSavedRun(new Continue());
			request.awaitTheThread();
			work.accept(process);
			return copyOf(ofTheProcess);
		}
		finally {
			request.letItGoOn();
			ofTheOtherRun.letItGoOn();
		}
	}

	private void assertCanContinue(Path files) {
		Map<String, ReportedError> reasons = reasonsIn(files);
		assertTrue(reasons.containsKey(RUN), "the file has the run");
		assertNull(reasons.get(RUN), "the reason why the run cannot continue");
	}

	private static void assertHasTooManyCrashes(ReportedError reason) {
		assertNotNull(reason, "the reason why the run cannot continue");
		assertErrors(List.of(reason), "null null too-many-crashes");
	}

	/// What a process that starts with a copy of the files gives core, by run ID. The files themselves do not change.
	private Map<String, ReportedError> reasonsIn(Path files) {
		try (EngineWithAWorkingFile process = engine.nextProcess(copyOf(files))) {
			Map<String, ReportedError> reasons = new HashMap<>();
			process.savedRuns().forEach(run -> reasons.put(run.run(), run.reason()));
			assertEquals(process.savedRuns().size(), reasons.size(), "the runs of the file");
			return reasons;
		}
	}

	private Path copyOf(Path files) {
		return WorkingFileCopy.of(files, copies).directory();
	}

}
