package io.opencelium.core.monitoring;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.springframework.stereotype.Component;

import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;

/**
 * Takes the reports of the engine for the run records. A report names its run only by the run ID, which the engine cannot
 * always prove. So a report changes only a run of the current tenant, which is the tenant of the start while the engine
 * runs in the same process.
 */
@Component
final class EngineReports implements RunReports {

	private static final RunError JOB_MESSAGE_REFUSED = new RunError("job-message-refused",
			"The engine cannot open the job message of the run.");

	private final RunRepository runs;

	private final Clock clock;

	EngineReports(RunRepository runs, Clock clock) {
		this.runs = runs;
		this.clock = clock;
	}

	/**
	 * Fails the run at this moment. A run that does not wait any more keeps its state and its errors, also a run that
	 * reached its latest start time.
	 */
	@Override
	public void jobMessageRefused(String run) {
		Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
		runs.failWaiting(run, now, JOB_MESSAGE_REFUSED);
	}

	@Override
	public void runEnded(RunEndReport end) {
		throw new UnsupportedOperationException();
	}

}
