package io.opencelium.core.monitoring;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadFactory;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.common.tenant.TenantId;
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
 * <li>Each other report comes on a thread of the run, which has no current tenant. {@link OpenRuns} gives the tenant of its
 * start.</li>
 * </ul>
 * A thread of a run waits for no write. The start and the end of a run each start a write at once. The changes of the
 * nodes stay in memory until the end of the run, and its write has all of them. Nothing changes for a run that this process
 * does not know.
 */
final class EngineReports implements RunReports {

	private static final Log log = LogFactory.getLog(EngineReports.class);

	private static final RunError JOB_MESSAGE_REFUSED = new RunError("job-message-refused",
			"The engine cannot open the job message of the run.");

	private final RunRepository runs;

	private final OpenRuns openRuns;

	private final TenantRunner tenantRunner;

	private final Clock clock;

	private final ThreadFactory writeThreads;

	/** Each run between the report of its start and the report of its end, by its run ID. No time removes a run from it. */
	private final Map<String, StartedRun> startedRuns = new ConcurrentHashMap<>();

	/** @param writeThreads makes a thread for each write of a run record that no thread of a run must wait for */
	EngineReports(RunRepository runs, OpenRuns openRuns, TenantRunner tenantRunner, Clock clock,
			ThreadFactory writeThreads) {
		this.runs = runs;
		this.openRuns = openRuns;
		this.tenantRunner = tenantRunner;
		this.clock = clock;
		this.writeThreads = writeThreads;
	}

	/**
	 * Fails the run at this moment. A run that does not wait any more keeps its state and its errors, also a run that
	 * reached its latest start time. This report comes in the thread of the start, and it returns after the write.
	 */
	@Override
	public void jobMessageRefused(String run) {
		runs.failWaiting(run, now(), List.of(JOB_MESSAGE_REFUSED));
	}

	/**
	 * Starts the run at this moment. The start of a run that this process does not know has no tenant, so it cannot change
	 * a run record. The log has a line then, because the engine executes a run whose run record does not show it.
	 */
	@Override
	public void runStarted(String run, List<String> nodes) {
		Optional<TenantId> tenant = openRuns.remove(run);
		if (tenant.isEmpty()) {
			log.warn("The engine started the run " + run + ", but this process does not know it, or not any more. Its run"
					+ " record does not show the start and the end.");
			return;
		}
		StartedRun started = new StartedRun(now(), nodes, writesOf(run, tenant.get()));
		startedRuns.put(run, started);
		started.writes().add(() -> runs.start(run, started.startedAt(), nodes));
	}

	@Override
	public void nodeStarted(String run, String alias) {
		StartedRun started = startedRuns.get(run);
		if (started != null) {
			started.nodeStarted(alias, now());
		}
	}

	@Override
	public void nodeEnded(NodeEndReport end) {
		StartedRun started = startedRuns.get(end.run());
		if (started != null) {
			started.nodeEnded(end.alias(), switch (end.state()) {
				case DONE -> NodeState.DONE;
				case FAILED -> NodeState.FAILED;
			}, end.statusCode(), end.branch(), now());
		}
	}

	/**
	 * Ends the run at this moment. A run that never started is failed with its errors and with each node as not started. It
	 * stays as it is when it reached its latest start time, because it is failed since then. This time is no limit for a run
	 * that started.
	 */
	@Override
	public void runEnded(RunEndReport end) {
		Instant endedAt = now();
		List<RunError> errors = end.errors().stream().map(RunError::of).toList();
		StartedRun started = startedRuns.remove(end.run());
		if (started == null) {
			openRuns.remove(end.run())
				.ifPresent(tenant -> writesOf(end.run(), tenant)
					.add(() -> runs.failWaiting(end.run(), endedAt, errors, end.nodes())));
			return;
		}
		RunState state = switch (end.state()) {
			case COMPLETED -> RunState.COMPLETED;
			case FAILED -> RunState.FAILED;
			case STOPPED ->
				throw new UnsupportedOperationException("The run record of a stopped run is not implemented yet.");
		};
		Map<String, RunNode> nodes = started.nodesAtTheEnd(endedAt);
		started.writes().add(() -> runs.end(end.run(), state, started.startedAt(), endedAt, nodes, errors));
	}

	private RunWrites writesOf(String run, TenantId tenant) {
		return new RunWrites(run, tenant, tenantRunner, writeThreads);
	}

	/** @return the time in the precision of the database */
	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MILLIS);
	}

}
