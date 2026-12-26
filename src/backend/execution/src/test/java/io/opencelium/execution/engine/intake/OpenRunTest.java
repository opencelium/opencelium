package io.opencelium.execution.engine.intake;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;
import io.opencelium.execution.secrets.RunKey;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;

import static io.opencelium.execution.engine.ProcessStopReason.PROCESS_ENDED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;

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

	/** A run whose flow started and does not come to its end, after the stop of its process. */
	private static OpenRun aStartedRun(String run, RunReports reports, RunKey key) {
		OpenRun open = new OpenRun(reports);
		open.setKey(key);
		open.runStarted(run, List.of("createCI_1"));
		open.stopByProcess(PROCESS_ENDED);
		return open;
	}

	private static RunKey newKey() {
		return new RunKey(SealedJobMessages.newRunKey());
	}

	/** An application without sufficient memory for the end of a run. */
	private static final class FailingEnd implements RunReports {

		private final RecordedReports others = new RecordedReports();

		@Override
		public void jobMessageRefused(String run) {
			others.jobMessageRefused(run);
		}

		@Override
		public void runStarted(String run, List<String> nodes) {
			others.runStarted(run, nodes);
		}

		@Override
		public void nodeStarted(String run, String alias) {
			others.nodeStarted(run, alias);
		}

		@Override
		public void nodeEnded(NodeEndReport end) {
			others.nodeEnded(end);
		}

		@Override
		public void runEnded(RunEndReport end) {
			throw new OutOfMemoryError("No memory for the end of the run.");
		}

	}

}
