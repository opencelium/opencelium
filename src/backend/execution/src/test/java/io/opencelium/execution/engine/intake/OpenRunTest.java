package io.opencelium.execution.engine.intake;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunReports;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.flow.Flow;
import io.opencelium.execution.engine.flow.NodeOutcome;
import io.opencelium.execution.secrets.RunKey;
import io.opencelium.execution.testsupport.fake.FakeConditions;
import io.opencelium.execution.testsupport.fake.FakeLoops;
import io.opencelium.execution.testsupport.fake.FakeNodes;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.NoReports;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static io.opencelium.execution.engine.ProcessStopReason.PROCESS_ENDED;
import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode404;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The end of a run whose thread still waits for its request after the 30 seconds of a planned stop. The process ends some
 * seconds later, so each such run ends at once, and its key is closed without its thread.
 */
@Timeout(60)
class OpenRunTest {

	private static final Instant LIMIT = Instant.parse("2030-01-02T02:00:30Z");

	private final RecordedReports reports = new RecordedReports();

	/** The 30 seconds are over. */
	private final MovedClock clock = new MovedClock(LIMIT);

	/** The caller ends 1 run after the other. A wait of 20 ms for each of them takes 20 seconds here. */
	@Test
	void awaitTheEndEndsEachOf1000RunsWithoutAWaitWhenTheLimitIsOver() {
		List<OpenRun> runs = IntStream.range(0, 1000).mapToObj(i -> aStartedRun("run-" + i, reports, newKey())).toList();

		assertTimeout(Duration.ofSeconds(10),
				() -> IntStream.range(0, 1000).forEach(i -> runs.get(i).awaitTheEnd("run-" + i, clock, LIMIT)));

		assertEquals(1000, reports.ended().size(), "the number of the reports of an end");
	}

	@Test
	void awaitTheEndClosesTheKeyWhenItEndsTheRunAtTheLimit() {
		RunKey key = newKey();
		OpenRun run = aStartedRun("run-1", reports, key);

		run.awaitTheEnd("run-1", clock, LIMIT);

		assertThrows(IllegalStateException.class, key::secretKey);
	}

	@Test
	void awaitTheEndClosesTheKeyWhenTheReportOfTheEndFails() {
		RunKey key = newKey();
		OpenRun run = aStartedRun("run-1", new FailingEnd(), key);

		run.awaitTheEnd("run-1", clock, LIMIT);

		assertThrows(IllegalStateException.class, key::secretKey);
	}

	/** The mistake waits until {@code notify_1} of the other branch is open, so the process ends with an open node. */
	@Test
	void awaitTheEndReportsTheMistakeAndTheAcceptedErrorIn2ListsWhen1NodeHasBothInDifferentRounds() {
		FakeNodes nodes = new FakeNodes(reports);
		StopPoint open = nodes.hold("notify_1");
		nodes
			.with("createCI_1", List.of(1), () -> new NodeOutcome.FailedAndContinues(404, statusCode404("createCI_1")))
			.with("createCI_1", List.of(2), () -> {
				open.awaitTheThread();
				return new NodeOutcome.Failed(null, List.of(aMissingValue(List.of())));
			});
		List<OrderEntry> order = List.of(new Parallel("parallel_1",
				List.of(List.of(new Loop("loop_1", List.of(new Step("createCI_1")))), List.of(new Step("notify_1")))));
		OpenRun run = aRunWithAnOpenFlow("run-1", reports, newKey());

		Thread.ofVirtual()
			.start(() -> new Flow("run-1", nodes, new FakeConditions(), new FakeLoops().with("loop_1", 4), run,
					Thread.ofVirtual().factory(), run.stopSign(), FlowFixture.NO_CONNECTORS)
				.walk(order));
		awaitTheStep("node-ended loop_1 stopped null");
		run.stopByProcess(PROCESS_ENDED);
		run.awaitTheEnd("run-1", clock, LIMIT);
		open.letItGoOn();

		assertEquals(List.of(new RunEndReport("run-1", RunEndState.FAILED, List.of(aMissingValue(List.of(2))),
				List.of(statusCode404("createCI_1", List.of(1))), List.of())), reports.ended());
	}

	private static ReportedError aMissingValue(List<Integer> rounds) {
		return new ReportedError("createCI_1", "/draft/nodes/createCI_1/request/body/title", "missing-value", null, null,
				null, "no-place", null, null, null, "The field 'title' has no value.", rounds);
	}

	private void awaitTheStep(String step) {
		long start = System.nanoTime();
		while (!reports.steps().contains(step)) {
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(10), () -> "the flow comes to: " + step);
			Thread.onSpinWait();
		}
	}

	/** A run whose flow started and does not come to its end, after the stop of its process. */
	private static OpenRun aStartedRun(String run, RunReports reports, RunKey key) {
		OpenRun open = aRunWithAnOpenFlow(run, reports, key);
		open.stopByProcess(PROCESS_ENDED);
		return open;
	}

	private static OpenRun aRunWithAnOpenFlow(String run, RunReports reports, RunKey key) {
		OpenRun open = new OpenRun(reports);
		open.setKey(key);
		open.runStarted(run, List.of("createCI_1"));
		return open;
	}

	private static RunKey newKey() {
		return new RunKey(SealedJobMessages.newRunKey());
	}

	/** An application without sufficient memory for the end of a run. */
	private static final class FailingEnd extends NoReports {

		@Override
		public void runEnded(RunEndReport end) {
			throw new OutOfMemoryError("No memory for the end of the run.");
		}

	}

}
