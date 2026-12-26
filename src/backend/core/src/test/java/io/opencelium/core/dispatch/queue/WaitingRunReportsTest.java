package io.opencelium.core.dispatch.queue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunReports;
import io.opencelium.core.testsupport.MutableClock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * A run gives back its space at a report of the engine, also when the database refuses the change of the run record. The
 * database refuses each change in these tests, and 1 run uses the full limit of 100 bytes.
 */
class WaitingRunReportsTest {

	private static final Instant LATEST_START_TIME = Instant.parse("2030-01-02T03:00:00Z");

	private final WaitingRuns waitingRuns = new WaitingRuns(new MutableClock(Instant.parse("2030-01-02T02:00:00Z")));

	private final WaitingRunReports reports = new WaitingRunReports(waitingRuns, new RefusedChanges());

	@BeforeEach
	void useTheFullLimit() {
		assertThat(waitingRuns.add("run1", 100, LATEST_START_TIME, 100)).as("the first run").isTrue();
	}

	@Test
	void jobMessageRefusedGivesBackTheSpaceOfTheRunWhenTheDatabaseRefusesTheChange() {
		assertThatExceptionOfType(DataAccessResourceFailureException.class)
			.isThrownBy(() -> reports.jobMessageRefused("run1"));

		assertThat(waitingRuns.add("run2", 100, LATEST_START_TIME, 100)).as("the next run").isTrue();
	}

	@Test
	void runStartedGivesBackTheSpaceOfTheRunWhenTheDatabaseRefusesTheChange() {
		assertThatExceptionOfType(DataAccessResourceFailureException.class)
			.isThrownBy(() -> reports.runStarted("run1", List.of("request_1")));

		assertThat(waitingRuns.add("run2", 100, LATEST_START_TIME, 100)).as("the next run").isTrue();
	}

	@Test
	void runEndedGivesBackTheSpaceOfTheRunWhenTheDatabaseRefusesTheChange() {
		RunEndReport end = new RunEndReport("run1", RunEndState.FAILED, List.of(), List.of());

		assertThatExceptionOfType(DataAccessResourceFailureException.class).isThrownBy(() -> reports.runEnded(end));

		assertThat(waitingRuns.add("run2", 100, LATEST_START_TIME, 100)).as("the next run").isTrue();
	}

	/** The run records while the database does not accept a change. */
	private static final class RefusedChanges implements RunReports {

		@Override
		public void jobMessageRefused(String run) {
			throw new DataAccessResourceFailureException("no database");
		}

		@Override
		public void runStarted(String run, List<String> nodes) {
			throw new DataAccessResourceFailureException("no database");
		}

		@Override
		public void nodeStarted(String run, String alias) {
			throw new DataAccessResourceFailureException("no database");
		}

		@Override
		public void nodeEnded(NodeEndReport end) {
			throw new DataAccessResourceFailureException("no database");
		}

		@Override
		public void runEnded(RunEndReport end) {
			throw new DataAccessResourceFailureException("no database");
		}

	}

}
