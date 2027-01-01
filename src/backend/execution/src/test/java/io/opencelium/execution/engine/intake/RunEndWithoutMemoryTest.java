package io.opencelium.execution.engine.intake;

import java.time.Clock;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunReports;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.ProcessStopReason;
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.HeldThreads;
import io.opencelium.execution.testsupport.fake.NoReports;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.SharedWorkingFile;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A run uses a place of the application until the report of its end. So the thread of a run never ends without this report,
 * also when the JVM has no memory for it: a first fault ends the run, and the work that makes the error of the run fails
 * too, for example the text for the application log.
 * <ul>
 * <li>The run is failed with {@code internal-error} and an error ID. A run whose flow did not start has the alias of each
 * node in this report.</li>
 * <li>The application gets the end 1 time, also when it fails to take it.</li>
 * <li>A run whose thread cannot start has no report. The failure comes to the caller, who ends the run.</li>
 * </ul>
 */
@Timeout(60)
class RunEndWithoutMemoryTest {

	/** 1 hour before the latest start time of the run. */
	private static final Clock CLOCK = Clock.fixed(Instant.parse("2030-01-02T02:00:00Z"), ZoneOffset.UTC);

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final SealedJobMessages core = new SealedJobMessages();

	private final RecordedReports reports = new RecordedReports();

	private final HeldThreads threads = new HeldThreads();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	/** With 2 failures, the log line about the first failure fails too. */
	@ParameterizedTest(name = "{0} more failures")
	@ValueSource(ints = { 1, 2 })
	void startReportsTheEndWithEachNodeWhenTheErrorOfAFaultInTheExaminationCannotBeMade(int moreFailures)
			throws Exception {
		RunScriptEngine withoutMemory = FakeRunScriptEngine.thatGives(_ -> {
			throw new FaultWithoutItsLines(moreFailures);
		});

		intakeWith(reports, Optional.of(withoutMemory), threads)
			.start(core.seal(WorkflowFixture.withOrder(new Script("prepare_1"), new Script("prepare_2")).jobMessage()));
		threads.runToTheEnd();

		assertEquals(List.of(), reports.steps(), "the reports of a start or of a node");
		assertFailedWithAnInternalError("prepare_1", "prepare_2");
	}

	@ParameterizedTest(name = "{0} more failures")
	@ValueSource(ints = { 1, 2 })
	void startReportsTheEndWithEachNodeWhenTheErrorOfAFaultBeforeTheFirstNodeCannotBeMade(int moreFailures)
			throws Exception {
		reports.failAtTheStartOfARun(new FaultWithoutItsLines(moreFailures));

		intakeWith(reports, Optional.empty(), threads).start(core.seal(aRunWithoutARequest()));
		threads.runToTheEnd();

		assertEquals(List.of(), reports.steps(), "the reports of a start or of a node");
		assertFailedWithAnInternalError("if_1", "if_2");
	}

	/** The flow makes the error first, and then the execution of the run tries it again. */
	@ParameterizedTest(name = "{0} more failures")
	@ValueSource(ints = { 2, 3 })
	void startReportsTheEndWithoutANodeWhenTheErrorOfAFaultInTheFlowCannotBeMade(int moreFailures) throws Exception {
		reports.atTheStartOfTheNode("if_2", () -> {
			throw new FaultWithoutItsLines(moreFailures);
		});

		intakeWith(reports, Optional.empty(), threads).start(core.seal(aRunWithoutARequest()));
		threads.runToTheEnd();

		assertEquals(List.of("run-started if_1 if_2", "node-started if_1", "node-ended if_1 done null then"),
				reports.steps());
		assertFailedWithAnInternalError();
	}

	/** Nobody can say what the application did before its failure, so a second report could end the run 2 times. */
	@Test
	void startReportsTheEnd1TimeWhenTheApplicationFailsToTakeIt() throws Exception {
		AtomicInteger ends = new AtomicInteger();

		intakeWith(new FailingEnd(ends), Optional.empty(), threads).start(core.seal(aRunWithoutARequest()));
		threads.runToTheEnd();

		assertEquals(1, ends.get(), "the number of the reports of the end");
	}

	/** The wait at the end of the process returns at once, because the intake does not have the run any more. */
	@Test
	void startThrowsAndReportsNothingWhenTheThreadOfTheRunCannotStart() {
		OutOfMemoryError noThread = new OutOfMemoryError("No memory for a thread.");
		RunIntake intake = intakeWith(reports, Optional.empty(), _ -> {
			throw noThread;
		});
		byte[] jobMessage = core.seal(aRunWithoutARequest());

		OutOfMemoryError thrown = assertThrows(OutOfMemoryError.class, () -> intake.start(jobMessage));

		assertSame(noThread, thrown);
		intake.stopOpenRuns(RUN::equals, ProcessStopReason.PROCESS_ENDED);
		assertEquals(List.of(), reports.ended(), "the reports of the end");
		assertEquals(List.of(), reports.refused(), "the refused job messages");
	}

	/** 2 nodes that send nothing, so the run is completed without a fault. */
	private static JobMessage aRunWithoutARequest() {
		String condition = "{ \"type\": \"if\", \"condition\": \"1 == 1\" }";
		return WorkflowFixture.withOrder(new If("if_1", List.of(), List.of()), new If("if_2", List.of(), List.of()))
			.withNode("if_1", condition)
			.withNode("if_2", condition)
			.jobMessage();
	}

	/** The run has 1 report of its end. */
	private void assertFailedWithAnInternalError(String... nodes) {
		assertEquals(1, reports.ended().size(), "the number of the reports of the end");
		RunEndReport end = reports.ended().getFirst();
		assertEquals(RUN, end.run());
		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(List.of("internal-error"), end.errors().stream().map(ReportedError::code).toList());
		String errorId = end.errors().getFirst().errorId();
		assertFalse(errorId == null || errorId.isBlank(), "the report has an error ID");
		assertEquals(List.of(nodes), end.nodes().stream().sorted().toList());
	}

	private RunIntake intakeWith(RunReports reports, Optional<RunScriptEngine> scriptEngine, ThreadFactory threads) {
		return new RunIntake(new JobMessageOpen(core.keys()), SharedWorkingFile.get(), reports, CLOCK,
				new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS), scriptEngine),
				new RunExecution(NodeFixture.actionWith(EVALUATION_THREADS), EVALUATION_THREADS,
						CalculationFixture.calculation(),
						new ConnectorCounts(System::nanoTime, InstantSource.system()), new UsedRunTimes()),
				threads);
	}

	/**
	 * A fault of a JVM without memory. The engine reads the lines of its stack trace for the application log, and this read is
	 * the next failure. The last failure has its lines.
	 */
	private static final class FaultWithoutItsLines extends OutOfMemoryError {

		private final int moreFailures;

		FaultWithoutItsLines(int moreFailures) {
			super("No memory, and " + moreFailures + " more failures.");
			this.moreFailures = moreFailures;
		}

		@Override
		public StackTraceElement[] getStackTrace() {
			throw moreFailures == 1 ? new OutOfMemoryError("No memory for the lines.")
					: new FaultWithoutItsLines(moreFailures - 1);
		}

	}

	/** An application without sufficient memory for the end of a run. It takes each other report. */
	private static final class FailingEnd extends NoReports {

		private final AtomicInteger ends;

		FailingEnd(AtomicInteger ends) {
			this.ends = ends;
		}

		@Override
		public void runEnded(RunEndReport end) {
			ends.incrementAndGet();
			throw new OutOfMemoryError("No memory for the end of the run.");
		}

	}

}
