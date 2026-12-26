package io.opencelium.execution.engine.intake;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.JobMessageStart;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.HeldThreads;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.aJobMessage;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.newRunKey;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The run intake accepts a job message that the engine can open, before the latest start time of its run,
 * 2030-01-02T03:00:00Z.
 * <ul>
 * <li>It reports each job message that the engine cannot open, with the run ID that the bytes name: a changed job message,
 * an unknown format number, and a signature of another key.</li>
 * <li>It reports nothing for bytes that name no run.</li>
 * <li>It does not accept a job message at the latest start time or later. This is no refused job message, because core
 * calculates the end of the wait itself.</li>
 * </ul>
 * The start of an accepted job message gives the run its own thread, on which the engine examines the workflow. A workflow
 * with a mistake gives 1 report: the run is failed, with all errors and with the alias of each node. A script is such a
 * mistake, because the engine cannot run it. A run without a mistake executes on this thread, also with an IF and a
 * Parallel. A mistake after an IF or a Parallel fails the run before its first node.
 */
class RunIntakeTest {

	private static final String BEFORE_THE_LATEST_START_TIME = "2030-01-02T02:59:59.999Z";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final SealedJobMessages core = new SealedJobMessages();

	private final RecordedReports reports = new RecordedReports();

	private final HeldThreads threads = new HeldThreads();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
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

	/** The nodes in the LOOP and after it have no mistake, and the report names them too. */
	@Test
	void startReportsTheFailedRunWithBothErrorsAndEachNodeWhenTheWorkflowHas2Mistakes() throws Exception {
		start(aWorkflowWith2Mistakes());

		RunEndReport end = singleEnd();
		assertEquals(RUN, end.run());
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "loop_1 /draft/nodes/loop_1 loop-not-supported",
				"getTickets_1 /draft/nodes/getTickets_1/method incorrect-value");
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
		assertErrors(end.errors(), "loop_1 /draft/nodes/loop_1 loop-not-supported",
				"getTickets_1 /draft/nodes/getTickets_1/method incorrect-value");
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

	/** Core gives such a run its own error, so the errors of the workflow must not replace it. */
	@Test
	void startReportsNothingWhenTheLatestStartTimeIsThereAndTheWorkflowHasAMistake() throws Exception {
		intakeAt("2030-01-02T03:00:00Z").start(core.seal(aWorkflowWith2Mistakes()));
		threads.runToTheEnd();

		assertEquals(List.of(), reports.refused());
		assertEquals(List.of(), reports.ended());
	}

	/** The run got its thread in time. Core shows it as failed since its latest start time, so a report has no use. */
	@Test
	void startReportsNothingWhenTheLatestStartTimeComesWhileAScriptWaitsForTheScriptEngine() throws Exception {
		RunScriptEngine busy = FakeRunScriptEngine.thatGives(new ScriptPreparation.NoFreeThread());

		intakeAt(BEFORE_THE_LATEST_START_TIME, Optional.of(busy))
			.start(core.seal(aSequenceWith(new Script("prepare_1")).jobMessage()));
		threads.runToTheEnd();

		assertEquals(List.of(), reports.ended());
		assertEquals(List.of(), reports.steps(), "the reports of a start or of a node");
		assertEquals(List.of(), reports.refused());
	}

	/** The method {@code TRACE}, which a save accepts, and a LOOP. */
	private static JobMessage aWorkflowWith2Mistakes() {
		return WorkflowFixture.withALoop().withAnIncorrectMethod("getTickets_1").jobMessage();
	}

	/** Starts the run before its latest start time, and waits for the end of its thread. */
	private void start(JobMessage message) throws InterruptedException {
		intakeAt(BEFORE_THE_LATEST_START_TIME).start(core.seal(message));
		threads.runToTheEnd();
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
		return new RunIntake(new JobMessageOpen(core.keys()), reports, Clock.fixed(Instant.parse(now), ZoneOffset.UTC),
				new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS), scriptEngine),
				new RunExecution(NodeFixture.actionWith(EVALUATION_THREADS), EVALUATION_THREADS,
						CalculationFixture.calculation()),
				threads);
	}

}
