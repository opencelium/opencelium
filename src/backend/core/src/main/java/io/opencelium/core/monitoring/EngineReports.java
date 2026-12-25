package io.opencelium.core.monitoring;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.springframework.stereotype.Component;

import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;
import io.opencelium.core.tenant.TenantRunner;

/**
 * Takes the reports of the engine for the run records. A report names its run only by the run ID, and it never chooses the
 * tenant:
 * <ul>
 * <li>The engine cannot prove the run ID of a refused job message. So this report changes only a run of the current tenant,
 * which is the tenant of the start while the engine runs in the same process.</li>
 * <li>The end of a run comes on the thread of the run, which has no current tenant. {@link OpenRuns} gives the tenant of its
 * start.</li>
 * </ul>
 */
@Component
final class EngineReports implements RunReports {

	private static final RunError JOB_MESSAGE_REFUSED = new RunError("job-message-refused",
			"The engine cannot open the job message of the run.");

	private final RunRepository runs;

	private final OpenRuns openRuns;

	private final TenantRunner tenantRunner;

	private final Clock clock;

	EngineReports(RunRepository runs, OpenRuns openRuns, TenantRunner tenantRunner, Clock clock) {
		this.runs = runs;
		this.openRuns = openRuns;
		this.tenantRunner = tenantRunner;
		this.clock = clock;
	}

	/**
	 * Fails the run at this moment. A run that does not wait any more keeps its state and its errors, also a run that
	 * reached its latest start time.
	 */
	@Override
	public void jobMessageRefused(String run) {
		runs.failWaiting(run, now(), List.of(JOB_MESSAGE_REFUSED));
	}

	@Override
	public void runStarted(String run, List<String> nodes) {
		throw new UnsupportedOperationException("A run record holds no start of a run yet.");
	}

	@Override
	public void nodeStarted(String run, String alias) {
		throw new UnsupportedOperationException("A run record holds no start of a node yet.");
	}

	@Override
	public void nodeEnded(NodeEndReport end) {
		throw new UnsupportedOperationException("A run record holds no end of a node yet.");
	}

	/**
	 * Fails the run at this moment, with its errors and with each node as not started. A run that does not wait any more
	 * stays as it is, also a run that reached its latest start time. Nothing changes for a run that this process does not
	 * know.
	 */
	@Override
	public void runEnded(RunEndReport end) {
		openRuns.remove(end.run()).ifPresent(tenant -> tenantRunner.run(tenant, changeOf(end)));
	}

	/** @return the change of the run record; a switch expression, so that a new end state does not compile without one */
	private Runnable changeOf(RunEndReport end) {
		return switch (end.state()) {
			case COMPLETED -> throw new UnsupportedOperationException("A run record holds no completed run yet.");
			case FAILED -> () -> runs.failWaiting(end.run(), now(), end.errors().stream().map(RunError::of).toList(),
					end.nodes());
		};
	}

	/** @return the time in the precision of the database */
	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MILLIS);
	}

}
