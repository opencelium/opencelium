package io.opencelium.execution.engine.intake;

import java.nio.file.Path;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.connector.ConnectorLimits.Pace;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.JobMessageStart;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.ProcessStopReason;
import io.opencelium.execution.engine.SavedRun;
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.secrets.EngineKeys;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;
import io.opencelium.execution.state.WorkingFile;
import io.opencelium.execution.state.WorkingFileException;
import io.opencelium.execution.testsupport.fake.DiskWithoutWrites;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.HeldThreads;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fake.TimeZoneWithAFullMemory;
import io.opencelium.execution.testsupport.fake.WatchedRequests;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.SharedWorkingFile;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.aJobMessage;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.newRunKey;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The run intake accepts a job message that the engine can open, before the latest start time of its run,
 * 2030-01-02T03:00:00Z.
 * <ul>
 * <li>It reports each job message that the engine cannot open, with the run ID that the bytes name: a changed job message,
 * an unknown format number, and a signature of another key.</li>
 * <li>It reports nothing for bytes that name no run.</li>
 * <li>It does not accept a job message at the latest start time or later. This is no refused job message.</li>
 * </ul>
 * Each job message that the engine can open gives 1 report of the end of its run, whatever ends the run. A run uses a place
 * of the application until this report, so a run without it would keep the place for all time. This also applies to a run
 * whose flow never starts:
 * <ul>
 * <li>Its latest start time comes: before the job message, during the wait of its thread, or during the wait of a script for
 * the script engine. The run is failed with {@code start-too-late}, and no mistake of its workflow replaces this error.</li>
 * <li>Its process stops it, because the database does not answer. The run is failed with {@code database-lost}.</li>
 * <li>An OpenCelium user stops it. The run is stopped, also when its latest start time comes after the stop.</li>
 * <li>The disk refuses the write of its job message. The run is failed with {@code saved-data-not-usable}.</li>
 * <li>The JVM has a fault, also before the examination of its workflow. The run is failed with {@code internal-error} and an
 * error ID.</li>
 * </ul>
 * Such a report is the only one of the run, so it has the alias of each node. A run without a start gets no report at the
 * end of its process, because the next process starts it.
 * <p>
 * The start of an accepted job message gives the run its own thread, on which the engine examines the workflow. A workflow
 * with a mistake gives 1 report: the run is failed, with all errors and with the alias of each node. A script is such a
 * mistake, because the engine cannot run it. A run without a mistake executes on this thread, also with an IF and a
 * Parallel. A mistake after an IF or a Parallel fails the run before its first node.
 * <p>
 * The job message is in the working file before the run has a thread. The data of the run stays there until the confirmation
 * of its end, also when its flow never starts. A job message that the intake does not accept, and a run without a thread,
 * leave no data: nobody confirms their end. A crash of the process directly after this write counts for the run.
 */
@Timeout(60)
class RunIntakeTest {

	private static final String BEFORE_THE_LATEST_START_TIME = "2030-01-02T02:59:59.999Z";

	private static final Instant LATEST_START_TIME = Instant.parse("2030-01-02T03:00:00Z");

	private static final String SECOND_RUN = "5a0b1d38e2c95f70b46d81e32fa9c704";

	private static final String THIRD_RUN = "6b1c2e49f3da6081c57e92f430bad815";

	private static final ConnectorLimits ONLY_1_IN_AN_HOUR = new ConnectorLimits(null, new Pace(1, 3_600));

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static final WatchedRequests REQUESTS = new WatchedRequests();

	private static WireMockServer externalSystem;

	private final SealedJobMessages core = new SealedJobMessages();

	private final RecordedReports reports = new RecordedReports();

	private final HeldThreads threads = new HeldThreads();

	@TempDir
	private Path dataDirectory;

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort().extensions(REQUESTS));
		externalSystem.start();
	}

	@AfterAll
	static void stopTheThreadsAndTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	/** Each page of a list has 2 of its 5 elements. */
	@BeforeEach
	void answerEachRequest() {
		REQUESTS.forget();
		externalSystem.resetAll();
		externalSystem.stubFor(any(anyUrl()).willReturn(okJson("{ \"items\": [ 1, 2 ], \"total\": 5 }")));
	}

	@Test
	void acceptGivesTheDataOfTheRunAndReportsNothingWhenTheLatestStartTimeIsLater() {
		Optional<OpenedJobMessage> accepted = intakeAt(BEFORE_THE_LATEST_START_TIME).accept(core.seal(aJobMessage()));

		assertEquals(Optional.of(aJobMessage()), accepted.map(OpenedJobMessage::message));
		assertEquals(List.of(), reports.refused());
	}

	@Test
	void acceptReportsTheRunWhenOneByteOfTheDataIsChanged() {
		byte[] jobMessage = core.seal(aJobMessage());
		jobMessage[jobMessage.length - SealedJobMessages.SIGNATURE_LENGTH - 1] ^= 1;

		assertRefused(jobMessage);
	}

	/** Each other part is correct, also the signature. */
	@Test
	void acceptReportsTheRunWhenTheFormatNumberIsUnknown() {
		assertRefused(core.seal(2, RUN, SealedJobMessages.textOf(aJobMessage()), newRunKey()));
	}

	@Test
	void acceptReportsTheRunWhenAnotherKeyMadeTheSignature() {
		assertRefused(new SealedJobMessages().signAgain(core.seal(aJobMessage())));
	}

	/** A later version of core can put other parts after the start, or fewer bytes than format 1 has. */
	@ParameterizedTest(name = "{0} bytes after the start")
	@ValueSource(ints = { 0, 10, 1000 })
	void acceptReportsTheRunWhenTheBytesAfterTheStartHaveAnotherForm(int length) {
		byte[] start = new JobMessageStart(2, RUN).toBytes();

		assertRefused(Arrays.copyOf(start, start.length + length));
	}

	@ParameterizedTest(name = "{0} bytes")
	@ValueSource(ints = { 0, 1, 1000 })
	void acceptGivesNothingAndReportsNothingWhenTheBytesNameNoRun(int length) {
		Optional<OpenedJobMessage> accepted = intakeAt(BEFORE_THE_LATEST_START_TIME).accept(new byte[length]);

		assertEquals(Optional.empty(), accepted);
		assertEquals(List.of(), reports.refused());
	}

	@ParameterizedTest(name = "at {0}")
	@ValueSource(strings = { "2030-01-02T03:00:00Z", "2030-01-02T03:00:00.001Z", "2030-02-01T00:00:00Z" })
	void acceptGivesNothingAndReportsNoRefusalWhenTheLatestStartTimeIsThere(String now) {
		Optional<OpenedJobMessage> accepted = intakeAt(now).accept(core.seal(aJobMessage()));

		assertEquals(Optional.empty(), accepted);
		assertEquals(List.of(), reports.refused());
	}

	/** The LOOP and the node in it have no mistake, and the report names them too. */
	@Test
	void startReportsTheFailedRunWithBothErrorsAndEachNodeWhenTheWorkflowHas2Mistakes() throws Exception {
		start(aWorkflowWith2Mistakes());

		RunEndReport end = singleEnd();
		assertEquals(RUN, end.run());
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "getTickets_1 /draft/nodes/getTickets_1/method incorrect-value",
				"sendReport_1 /draft/nodes/sendReport_1/method incorrect-value");
		assertEquals(List.of("createCI_1", "getTickets_1", "loop_1", "sendReport_1"),
				end.nodes().stream().sorted().toList());
		assertEquals(List.of(), reports.refused());
	}

	/** The stop is the first reason, so it gives the end state. The report still shows each mistake of the workflow. */
	@Test
	void startReportsTheStoppedRunWithBothErrorsWhenTheStopComesBeforeTheExaminationOfAWorkflowWith2Mistakes()
			throws Exception {
		RunIntake intake = intakeAt(BEFORE_THE_LATEST_START_TIME);
		intake.start(core.seal(aWorkflowWith2Mistakes()));

		intake.stop(RUN);
		threads.runToTheEnd();

		RunEndReport end = singleEnd();
		assertEquals(RunEndState.STOPPED, end.state());
		assertErrors(end.errors(), "getTickets_1 /draft/nodes/getTickets_1/method incorrect-value",
				"sendReport_1 /draft/nodes/sendReport_1/method incorrect-value");
		assertEquals(List.of("createCI_1", "getTickets_1", "loop_1", "sendReport_1"),
				end.nodes().stream().sorted().toList());
	}

	@Test
	void startReports100ErrorsAndEachNodeWhenTheWorkflowHas101Mistakes() throws Exception {
		start(WorkflowFixture.withIncorrectRequests(101).jobMessage());

		RunEndReport end = singleEnd();
		assertEquals(100, end.errors().size());
		assertEquals(IntStream.range(0, 101).mapToObj(i -> "request_" + i).sorted().toList(),
				end.nodes().stream().sorted().toList());
	}

	/** The first node reads the body of a webhook, which did not start the run. So the node fails, and it sends nothing. */
	@Test
	void startReportsTheStartOfTheRunAndItsFirstNodeWhenTheWorkflowHasAnIfAndAParallel() throws Exception {
		start(WorkflowFixture.withAnIfAndAParallel()
			.withRequestBody("getTickets_1", "{ \"title\": \"{#webhook.body.$.title}\" }")
			.jobMessage());

		assertEquals(List.of(
				"run-started getTickets_1 if_1 createCI_1 skipTicket_1 parallel_1 notify_1 closeTicket_1 sendReport_1",
				"node-started getTickets_1", "node-ended getTickets_1 failed null"), reports.steps());
		RunEndReport end = singleEnd();
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "getTickets_1 /draft/nodes/getTickets_1/request/body/title missing-value");
	}

	@Test
	void startReportsOnlyTheFailedRunWithEachNodeWhenANodeAfterAnIfAndAParallelHasAMistake() throws Exception {
		start(WorkflowFixture.withAnIfAndAParallel().withAnIncorrectMethod("sendReport_1").jobMessage());

		assertEquals(List.of(), reports.steps(), "the reports of a start or of a node");
		RunEndReport end = singleEnd();
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "sendReport_1 /draft/nodes/sendReport_1/method incorrect-value");
		assertEquals(
				List.of("closeTicket_1", "createCI_1", "getTickets_1", "if_1", "notify_1", "parallel_1", "sendReport_1",
						"skipTicket_1"),
				end.nodes().stream().sorted().toList());
	}

	/** The first node has no script, and it does not start either. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("workflowsWithAScript")
	void startReportsOnlyTheFailedRunWithEachNodeWhenALaterNodeHasAScript(WorkflowFixture workflow) throws Exception {
		start(workflow.jobMessage());

		RunEndReport end = singleEnd();
		assertEquals(RUN, end.run());
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "null null script-not-supported");
		assertEquals(List.of("getTickets_1", "prepare_1", "sendReport_1"), end.nodes().stream().sorted().toList());
		assertEquals(List.of(), reports.steps(), "the reports of a start or of a node");
		assertEquals(List.of(), reports.refused());
	}

	static Stream<Named<WorkflowFixture>> workflowsWithAScript() {
		return Stream.of(Named.of("a script node", aSequenceWith(new Script("prepare_1"))),
				Named.of("a script in a body", aSequenceWith(new Step("prepare_1")).withRequestBody("sendReport_1", """
						{ "team": { "$oc_script": { "code": "return 'hidden4711';" } } }""")));
	}

	/** The entry between 2 correct {@code request} nodes. No server listens at the address of the first node. */
	private static WorkflowFixture aSequenceWith(OrderEntry middle) {
		return WorkflowFixture.withOrder(new Step("getTickets_1"), middle, new Step("sendReport_1"))
			.withNode("getTickets_1", NodeFixture.getOf("http://127.0.0.1:1/tickets"));
	}

	/** The transport of the monolith calls the intake in the request of the start, which must not wait for a large workflow. */
	@Test
	void startEndsBeforeTheExaminationOfTheWorkflowWhenTheThreadOfTheRunWaits() throws Exception {
		intakeAt(BEFORE_THE_LATEST_START_TIME).start(core.seal(aWorkflowWith2Mistakes()));

		assertEquals(List.of(), reports.ended(), "a report before the thread of the run");
		threads.runToTheEnd();
		assertEquals(1, reports.ended().size(), "the reports of the thread of the run");
	}

	/** Core does not trust the workflow of such a job message, so the engine does not look for a mistake in it. */
	@Test
	void startReportsOnlyTheRefusalWhenTheJobMessageOfAWorkflowWithAMistakeIsChanged() throws Exception {
		byte[] jobMessage = core.seal(aWorkflowWith2Mistakes());
		jobMessage[jobMessage.length - 1] ^= 1;

		intakeAt(BEFORE_THE_LATEST_START_TIME).start(jobMessage);
		threads.runToTheEnd();

		assertEquals(List.of(RUN), reports.refused());
		assertEquals(List.of(), reports.ended());
	}

	/** The workflow has 2 mistakes, but a person cannot repair the late start in the workflow. */
	@ParameterizedTest(name = "at {0}")
	@ValueSource(strings = { "2030-01-02T03:00:00Z", "2030-01-02T03:00:00.001Z", "2030-02-01T00:00:00Z" })
	void startReportsOnlyStartTooLateWithEachNodeWhenTheLatestStartTimeIsThereAndTheWorkflowHasMistakes(String now)
			throws Exception {
		intakeAt(now).start(core.seal(aWorkflowWith2Mistakes()));
		threads.runToTheEnd();

		assertOnlyTheFailedRunWith("start-too-late", "createCI_1", "getTickets_1", "loop_1", "sendReport_1");
	}

	/** The run got its thread in time. */
	@Test
	void startReportsStartTooLateWithEachNodeWhenTheLatestStartTimeComesWhileAScriptWaitsForTheScriptEngine()
			throws Exception {
		RunScriptEngine busy = FakeRunScriptEngine.thatGives(new ScriptPreparation.NoFreeThread());

		intakeAt(BEFORE_THE_LATEST_START_TIME, Optional.of(busy))
			.start(core.seal(aSequenceWith(new Script("prepare_1")).jobMessage()));
		threads.runToTheEnd();

		assertOnlyTheFailedRunWith("start-too-late", "getTickets_1", "prepare_1", "sendReport_1");
	}

	@Test
	void startReportsStartTooLateWithEachNodeWhenTheLatestStartTimeComesBeforeTheThreadOfTheRun() throws Exception {
		MovedClock clock = new MovedClock(Instant.parse(BEFORE_THE_LATEST_START_TIME));
		intakeWith(clock, Optional.empty()).start(core.seal(aCorrectSequence()));
		clock.moveTo(LATEST_START_TIME);

		threads.runToTheEnd();

		assertOnlyTheFailedRunWith("start-too-late", "createCI_1", "notify_1");
	}

	/** The engine reads the time zone of the scripts first. The JVM does not have the memory for the rules of this time zone. */
	@Test
	void startReportsInternalErrorWithAnErrorIdAndEachNodeWhenTheMemoryIsFullBeforeTheExaminationOfTheWorkflow()
			throws Exception {
		RunScriptEngine scriptEngine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.Returned("null"));
		WorkflowFixture workflow = aSequenceWith(new Script("prepare_1"))
			.withTimeZone(TimeZoneWithAFullMemory.register());

		intakeAt(BEFORE_THE_LATEST_START_TIME, Optional.of(scriptEngine)).start(core.seal(workflow.jobMessage()));
		threads.runToTheEnd();

		assertOnlyTheFailedRunWith("internal-error", "getTickets_1", "prepare_1", "sendReport_1");
		String errorId = singleEnd().errors().getFirst().errorId();
		assertFalse(errorId == null || errorId.isBlank(), "the report has an error ID");
	}

	/** The stop is the first reason, so it gives the end state. */
	@Test
	void stopGivesTheStoppedRunWithEachNodeWhenTheLatestStartTimeComesAfterTheStopOfAWaitingRun() throws Exception {
		MovedClock clock = new MovedClock(Instant.parse(BEFORE_THE_LATEST_START_TIME));
		RunIntake intake = intakeWith(clock, Optional.empty());
		intake.start(core.seal(aCorrectSequence()));

		intake.stop(RUN);
		clock.moveTo(LATEST_START_TIME);
		threads.runToTheEnd();

		RunEndReport end = singleEnd();
		assertEquals(RUN, end.run());
		assertEquals(RunEndState.STOPPED, end.state());
		assertEquals(List.of("createCI_1", "notify_1"), end.nodes().stream().sorted().toList());
		assertEquals(List.of(), reports.steps(), "the reports of a start or of a node");
	}

	/** The thread of the run did no work before the stop, and it goes on after it. */
	@Test
	void stopOpenRunsReportsTheFailedRunWithEachNodeWhenTheDatabaseIsLostAndTheRunWaitsForItsThread() throws Exception {
		RunIntake intake = intakeAt(BEFORE_THE_LATEST_START_TIME);
		intake.start(core.seal(aCorrectSequence()));

		RunningCall<Object> stopping = RunningCall
			.start(Executors.callable(() -> intake.stopOpenRuns(RUN::equals, ProcessStopReason.DATABASE_LOST)))
			.untilItWaitsOrEnds();
		threads.runToTheEnd();
		stopping.result();

		assertOnlyTheFailedRunWith("database-lost", "createCI_1", "notify_1");
	}

	/** The thread of the run goes on only after the call, when the process ends. */
	@Test
	void stopOpenRunsReturnsAndReportsNothingWhenTheRunHasNoThreadFor30Seconds() throws Exception {
		MovedClock clock = new MovedClock(Instant.parse("2030-01-02T02:00:00Z"));
		RunIntake intake = intakeWith(clock, Optional.empty());
		intake.start(core.seal(aCorrectSequence()));

		RunningCall<Object> stopping = RunningCall
			.start(Executors.callable(() -> intake.stopOpenRuns(RUN::equals, ProcessStopReason.PROCESS_ENDED)))
			.untilItWaitsOrEnds();
		clock.moveTo(Instant.parse("2030-01-02T02:00:30Z"));
		stopping.result();

		assertEquals(List.of(), reports.ended(), "the reports of an end at the end of the call");
		threads.runToTheEnd();
		assertEquals(List.of(), reports.ended(), "the reports of an end after the call");
		assertEquals(List.of(), reports.steps(), "the reports of a start or of a node");
	}

	/** Each answer waits for the third request, but not longer than 1 second. */
	@Test
	void startHas1OpenRequestForEachTenantAndFailsNoRunWhen3RunsNeedAConnectorThatPermitsOnly1() throws Exception {
		AtomicInteger open = new AtomicInteger();
		AtomicInteger mostTogether = new AtomicInteger();
		CountDownLatch all = new CountDownLatch(3);
		REQUESTS.during(_ -> {
			mostTogether.accumulateAndGet(open.incrementAndGet(), Math::max);
			all.countDown();
			await(all, Duration.ofSeconds(1));
			open.decrementAndGet();
		});
		WorkflowFixture workflow = aWorkflowWith(new ConnectorLimits(1, null), new Step("getTickets_1"));
		RunIntake intake = intakeAt(BEFORE_THE_LATEST_START_TIME);

		intake.start(core.seal(workflow.jobMessage(RUN, TenantId.of("acme"))));
		intake.start(core.seal(workflow.jobMessage(SECOND_RUN, TenantId.of("acme"))));
		intake.start(core.seal(workflow.jobMessage(THIRD_RUN, TenantId.of("globex"))));
		threads.runToTheEnd();

		assertEquals(2, mostTogether.get(), "the most open requests of the 2 tenants together");
		assertEquals(3, numberOfRequests(), "the requests");
		assertEquals(List.of(RunEndState.COMPLETED, RunEndState.COMPLETED, RunEndState.COMPLETED),
				reports.ended().stream().map(RunEndReport::state).toList());
	}

	@Test
	void stopEndsTheRunAndDoesNotStartTheNodeWhenItWaitsForAConnectorWithAPace() throws Exception {
		RunEndReport end = stopInTheWaitAfterTheFirstRequest(
				aWorkflowWith(ONLY_1_IN_AN_HOUR, new Step("createCI_1"), new Step("notify_1")));

		assertEquals(RunEndState.STOPPED, end.state());
		assertEquals(List.of(), end.errors());
		assertEquals(List.of("run-started createCI_1 notify_1", "node-started createCI_1",
				"node-ended createCI_1 done 200"), reports.steps());
		assertEquals(1, numberOfRequests(), "the requests");
	}

	@Test
	void stopEndsTheRunWithTheStoppedNodeWhenItsSecondPageWaitsForAConnectorWithAPace() throws Exception {
		Pagination byOffset = new Pagination("offset", "startAt", null, null, null, "body.$.items", "body.$.total",
				null);
		WorkflowFixture workflow = aWorkflowWith(ONLY_1_IN_AN_HOUR, new Step("getItems_1"))
			.withNode("getItems_1",
					NodeFixture.operationOf("GET", "{url}/items", "\"request\": { \"query\": { \"startAt\": 0 } }"))
			.withOperation("getItems_1", aConnector().withPagination(byOffset).operation());

		RunEndReport end = stopInTheWaitAfterTheFirstRequest(workflow);

		assertEquals(RunEndState.STOPPED, end.state());
		assertEquals(List.of(), end.errors());
		assertEquals(List.of("run-started getItems_1", "node-started getItems_1", "node-ended getItems_1 stopped 200"),
				reports.steps());
		assertEquals(1, numberOfRequests(), "the requests");
	}

	/** A run that sends all its requests ends before the stop. */
	private RunEndReport stopInTheWaitAfterTheFirstRequest(WorkflowFixture workflow) throws Exception {
		AtomicReference<Runnable> workOfTheRun = new AtomicReference<>();
		RunIntake intake = intakeWith(SealedJobMessages.AN_HOUR_BEFORE, Optional.empty(), work -> {
			workOfTheRun.set(work);
			return Thread.ofVirtual().unstarted(() -> {
			});
		});
		intake.start(core.seal(workflow.jobMessage()));
		RunningCall<Object> run = RunningCall.start(Executors.callable(workOfTheRun.get()));
		assertTrue(run.staysOpenFor(Duration.ofSeconds(1)), "the run waits for its second request");

		intake.stop(RUN);

		run.result();
		return singleEnd();
	}

	@Test
	void startSavesTheJobMessageBeforeItMakesTheThreadOfTheRun() {
		byte[] jobMessage = core.seal(aCorrectSequence());
		AtomicReference<Long> savedParts = new AtomicReference<>();
		try (WorkingFile file = openTheWorkingFile()) {
			intakeWith(file, BEFORE_THE_LATEST_START_TIME, work -> {
				savedParts.set(DataDirectoryFiles.partsIn(dataDirectory, jobMessage));
				return threads.newThread(work);
			}).start(jobMessage.clone());
		}

		assertEquals(jobMessage.length / 16, savedParts.get(), "the saved parts of 16 bytes when the thread is made");
	}

	@Test
	void savedRunsGivesTooManyCrashesWhenTheEarlierProcessCrashedBeforeItMadeTheThreadOfTheRun(@TempDir Path copies) {
		JobMessage message = WorkflowFixture.withOrder(new Step("createCI_1"))
			.withLimits(new RunLimits(20, 5, 1000, 500, 5, 10_000, 5, 128, 24, 1))
			.jobMessage();
		AtomicReference<Path> crash = new AtomicReference<>();
		try (WorkingFile file = openTheWorkingFile()) {
			intakeWith(file, BEFORE_THE_LATEST_START_TIME, work -> {
				crash.set(WorkingFileCopy.of(dataDirectory, copies).directory());
				return threads.newThread(work);
			}).start(core.seal(message));
		}

		try (WorkingFile next = WorkingFile.open(crash.get(), Thread.ofPlatform().daemon().factory())) {
			List<SavedRun> saved = intakeWith(next, BEFORE_THE_LATEST_START_TIME, threads).savedRuns();

			assertEquals(List.of(RUN), saved.stream().map(SavedRun::run).toList());
			assertNotNull(saved.getFirst().reason(), "the reason why the run cannot continue");
			assertErrors(List.of(saved.getFirst().reason()), "null null too-many-crashes");
		}
	}

	/** The data of the run has no damage, so the next start must find it. */
	@Test
	void savedRunsThrowsAndKeepsTheRunWhenTheMemoryIsNotEnoughToOpenItsJobMessage() {
		try (WorkingFile file = openTheWorkingFile()) {
			intakeWith(file, BEFORE_THE_LATEST_START_TIME, threads).start(core.seal(aCorrectSequence()));
			RunIntake withoutMemory = intakeWith(new KeysWithoutMemory(), file, BEFORE_THE_LATEST_START_TIME, threads);

			assertThrows(OutOfMemoryError.class, withoutMemory::savedRuns);

			assertTrue(DataDirectoryFiles.hold(dataDirectory, RUN), "the run ID in the files");
		}
	}

	/**
	 * The step gives as many bytes as the full memory of the JVM, and the file itself does not have them. The library of
	 * SQLite makes an {@code SQLException} from the missing memory.
	 */
	@Test
	void savedRunsThrowsAndKeepsTheRunWhenTheMemoryIsNotEnoughToReadItsStep(@TempDir Path copies) {
		try (WorkingFile file = openTheWorkingFile()) {
			intakeWith(file, BEFORE_THE_LATEST_START_TIME, threads).start(core.seal(aCorrectSequence()));
			file.saveStart(RUN, 1, "createCI_1", List.of(), Instant.parse("2030-01-02T02:00:00Z"));
		}
		Path files = WorkingFileCopy.of(dataDirectory, copies)
			.changedWith("ALTER TABLE step DROP COLUMN calculated")
			.changedWith("ALTER TABLE step ADD COLUMN calculated BLOB AS (zeroblob(" + Runtime.getRuntime().maxMemory() + "))")
			.directory();

		try (WorkingFile next = WorkingFile.open(files, Thread.ofPlatform().daemon().factory())) {
			RunIntake intake = intakeWith(next, BEFORE_THE_LATEST_START_TIME, threads);

			assertThrows(WorkingFileException.class, intake::savedRuns);

			assertTrue(DataDirectoryFiles.hold(files, RUN), "the run ID in the files");
		}
	}

	@Test
	void startSavesNothingWhenTheJobMessageIsChanged() {
		byte[] jobMessage = core.seal(aCorrectSequence());
		jobMessage[jobMessage.length - 1] ^= 1;
		try (WorkingFile file = openTheWorkingFile()) {
			intakeWith(file, BEFORE_THE_LATEST_START_TIME, threads).start(jobMessage);

			assertEquals(List.of(RUN), reports.refused());
			assertFalse(DataDirectoryFiles.hold(dataDirectory, RUN), "the run ID in the files");
		}
	}

	@Test
	void startSavesNothingWhenTheLatestStartTimeIsThere() {
		try (WorkingFile file = openTheWorkingFile()) {
			intakeWith(file, "2030-01-02T03:00:00Z", threads).start(core.seal(aCorrectSequence()));

			assertOnlyTheFailedRunWith("start-too-late", "createCI_1", "notify_1");
			assertFalse(DataDirectoryFiles.hold(dataDirectory, RUN), "the run ID in the files");
		}
	}

	/** The disk can get full after the engine told core that it can write. */
	@Test
	void startReportsOnlyTheFailedRunWithEachNodeWhenTheDiskRefusesTheWriteOfTheJobMessage() throws Exception {
		byte[] jobMessage = core.seal(aCorrectSequenceTo("http://127.0.0.1:" + externalSystem.port()));
		try (WorkingFile file = openTheWorkingFile()) {
			RunIntake intake = intakeWith(file, BEFORE_THE_LATEST_START_TIME, threads);

			try (DiskWithoutWrites _ = DiskWithoutWrites.refuseEachWrite()) {
				assertDoesNotThrow(() -> intake.start(jobMessage));
				threads.runToTheEnd();
			}

			assertOnlyTheFailedRunWith("saved-data-not-usable", "createCI_1", "notify_1");
			assertEquals(0, numberOfRequests(), "the requests of the run");
		}
	}

	/** The caller gets the failure and ends the run, so the engine gets no confirmation. */
	@Test
	void startLeavesNoDataOfTheRunWhenTheRunGetsNoThread() {
		try (WorkingFile file = openTheWorkingFile()) {
			RunIntake intake = intakeWith(file, BEFORE_THE_LATEST_START_TIME, _ -> {
				throw new OutOfMemoryError("The test gives no thread.");
			});

			assertThrows(OutOfMemoryError.class, () -> intake.start(core.seal(aCorrectSequence())));

			assertFalse(DataDirectoryFiles.hold(dataDirectory, RUN), "the run ID in the files");
		}
	}

	@Test
	void confirmEndDeletesTheDataOfTheRunWhenItsWorkflowHasAMistake() throws Exception {
		try (WorkingFile file = openTheWorkingFile()) {
			RunIntake intake = intakeWith(file, BEFORE_THE_LATEST_START_TIME, threads);
			intake.start(core.seal(aWorkflowWith2Mistakes()));
			threads.runToTheEnd();
			assertEquals(RunEndState.FAILED, singleEnd().state());
			assertTrue(DataDirectoryFiles.hold(dataDirectory, RUN), "the run ID before the confirmation");

			intake.confirmEnd(RUN);

			assertFalse(DataDirectoryFiles.hold(dataDirectory, RUN), "the run ID after the confirmation");
		}
	}

	@Test
	void confirmEndChangesNothingWhenTheEngineDoesNotHaveTheRun() {
		try (WorkingFile file = openTheWorkingFile()) {
			RunIntake intake = intakeWith(file, BEFORE_THE_LATEST_START_TIME, threads);
			intake.start(core.seal(aCorrectSequence()));

			intake.confirmEnd(SECOND_RUN);

			assertTrue(DataDirectoryFiles.hold(dataDirectory, RUN), "the run ID of the open run");
		}
	}

	private WorkingFile openTheWorkingFile() {
		return WorkingFile.open(dataDirectory, Thread.ofPlatform().daemon().factory());
	}

	private RunIntake intakeWith(WorkingFile file, String now, ThreadFactory threads) {
		return intakeWith(core.keys(), file, now, threads);
	}

	private RunIntake intakeWith(EngineKeys keys, WorkingFile file, String now, ThreadFactory threads) {
		return new RunIntake(new JobMessageOpen(keys), file, reports,
				Clock.fixed(Instant.parse(now), ZoneOffset.UTC),
				new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS), Optional.empty()),
				new RunExecution(NodeFixture.actionWith(EVALUATION_THREADS), EVALUATION_THREADS,
						CalculationFixture.calculation(),
						new ConnectorCounts(System::nanoTime, InstantSource.system()), new UsedRunTimes()),
				threads);
	}

	/** Each node of the order gets 1 page from the connector {@code tickets}. */
	private static WorkflowFixture aWorkflowWith(ConnectorLimits limits, Step... order) {
		NodeConnectorFixture connector = aConnector();
		WorkflowFixture workflow = WorkflowFixture.withOrder(order)
			.withConnector("tickets", connector.withConnectorLimits(limits).data());
		for (Step step : order) {
			workflow.withNode(step.alias(), NodeFixture.operationOf("{url}/tickets"))
				.withOperation(step.alias(), connector.operation());
		}
		return workflow;
	}

	private static NodeConnectorFixture aConnector() {
		return NodeConnectorFixture.aConnector("http://127.0.0.1:" + externalSystem.port());
	}

	private static int numberOfRequests() {
		return externalSystem.findAll(anyRequestedFor(anyUrl())).size();
	}

	private static void await(CountDownLatch latch, Duration longest) {
		try {
			latch.await(longest.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	/** No server listens at the address of its 2 nodes. */
	private static JobMessage aCorrectSequence() {
		return aCorrectSequenceTo("http://127.0.0.1:1");
	}

	/** 2 nodes in sequence without a mistake. */
	private static JobMessage aCorrectSequenceTo(String address) {
		String node = NodeFixture.getOf(address + "/tickets");
		return WorkflowFixture.withOrder(new Step("createCI_1"), new Step("notify_1"))
			.withNode("createCI_1", node)
			.withNode("notify_1", node)
			.jobMessage();
	}

	/** The method {@code TRACE}, which a save accepts, in 2 nodes. */
	private static JobMessage aWorkflowWith2Mistakes() {
		return WorkflowFixture.withALoop()
			.withAnIncorrectMethod("getTickets_1")
			.withAnIncorrectMethod("sendReport_1")
			.jobMessage();
	}

	/** Starts the run before its latest start time, and waits for the end of its thread. */
	private void start(JobMessage message) throws InterruptedException {
		intakeAt(BEFORE_THE_LATEST_START_TIME).start(core.seal(message));
		threads.runToTheEnd();
	}

	/** The run has 1 report: it is failed with this error for the full run, and it names each node. */
	private void assertOnlyTheFailedRunWith(String code, String... nodes) {
		RunEndReport end = singleEnd();
		assertEquals(RUN, end.run());
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "null null " + code);
		assertEquals(List.of(nodes), end.nodes().stream().sorted().toList());
		assertEquals(List.of(), reports.steps(), "the reports of a start or of a node");
		assertEquals(List.of(), reports.refused(), "the refused job messages");
	}

	private RunEndReport singleEnd() {
		assertEquals(1, reports.ended().size(), "the number of the reports of the end");
		return reports.ended().getFirst();
	}

	/** The intake gives no data of the run, and it reports the run 1 time. */
	private void assertRefused(byte[] jobMessage) {
		assertEquals(Optional.empty(), intakeAt(BEFORE_THE_LATEST_START_TIME).accept(jobMessage));
		assertEquals(List.of(RUN), reports.refused());
	}

	private RunIntake intakeAt(String now) {
		return intakeAt(now, Optional.empty());
	}

	private RunIntake intakeAt(String now, Optional<RunScriptEngine> scriptEngine) {
		return intakeWith(Clock.fixed(Instant.parse(now), ZoneOffset.UTC), scriptEngine);
	}

	private RunIntake intakeWith(Clock clock, Optional<RunScriptEngine> scriptEngine) {
		return intakeWith(clock, scriptEngine, threads);
	}

	private RunIntake intakeWith(Clock clock, Optional<RunScriptEngine> scriptEngine, ThreadFactory threads) {
		return new RunIntake(new JobMessageOpen(core.keys()), SharedWorkingFile.get(), reports, clock,
				new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS), scriptEngine),
				new RunExecution(NodeFixture.actionWith(EVALUATION_THREADS), EVALUATION_THREADS,
						CalculationFixture.calculation(),
						new ConnectorCounts(System::nanoTime, InstantSource.system()), new UsedRunTimes()),
				threads);
	}

	private static final class KeysWithoutMemory implements EngineKeys {

		@Override
		public PrivateKey engineKey() {
			throw new OutOfMemoryError("No memory for the key of the engine.");
		}

		@Override
		public PublicKey coreKey() {
			throw new OutOfMemoryError("No memory for the key of core.");
		}

	}

}
