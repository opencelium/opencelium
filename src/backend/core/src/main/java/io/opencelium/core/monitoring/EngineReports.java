package io.opencelium.core.monitoring;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadFactory;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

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
 * which is the tenant of the turn while the engine runs in the same process.</li>
 * <li>Each other report can come on a thread of the run, which has no current tenant. {@link OpenRuns} gives the tenant of
 * the run.</li>
 * </ul>
 * A thread of a run waits for no write. The start and the end of a run each start a write at once. The changes of the
 * nodes stay in memory for a short time, until {@link OpenRunRecords} asks for their write. The same call writes the signs
 * of life of the open runs. A change that the database did not accept stays too, also the one of the start or of the end.
 * The memory forgets a run when its end is in the run record, and then the {@link RunEndListener} learns it. Nothing changes
 * for a run that this process does not know.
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

	private final RunEndListener ends;

	/** Each run between the report of its start and the report of its end, by its run ID. No time removes a run from it. */
	private final Map<String, StartedRun> startedRuns = new ConcurrentHashMap<>();

	/**
	 * The writes of each run whose run record can need a later one, by its run ID: from the report of the start until the
	 * end of the run is in the run record. A run that ends before its start has only the write of the end.
	 */
	private final Map<String, RunWrites> openWrites = new ConcurrentHashMap<>();

	/**
	 * @param writeThreads makes a thread for each write of a run record that no thread of a run must wait for
	 * @param ends         learns each end of a run after its write
	 */
	EngineReports(RunRepository runs, OpenRuns openRuns, TenantRunner tenantRunner, Clock clock,
			ThreadFactory writeThreads, RunEndListener ends) {
		this.runs = runs;
		this.openRuns = openRuns;
		this.tenantRunner = tenantRunner;
		this.clock = clock;
		this.writeThreads = writeThreads;
		this.ends = ends;
	}

	/**
	 * Fails the run at this moment. A run that does not wait any more keeps its state and its errors. This report comes on the
	 * thread of the turn, and it returns after the write. Only a successful write proves that the run is one of the current
	 * tenant, so the memory forgets no other run.
	 */
	@Override
	public void jobMessageRefused(String run) {
		if (runs.failWaiting(run, now(), List.of(JOB_MESSAGE_REFUSED))) {
			openRuns.remove(run);
		}
	}

	/**
	 * Starts the run at this moment. The start of a run that this process does not know has no tenant, so it cannot change
	 * a run record. The log has a line then, because the engine executes a run whose run record does not show it.
	 */
	@Override
	public void runStarted(String run, List<String> nodes) {
		Optional<TenantId> tenant = openRuns.start(run);
		if (tenant.isEmpty()) {
			log.warn("The engine started the run " + run + ", but this process does not know it, or not any more. Its run"
					+ " record does not show the start and the end.");
			return;
		}
		StartedRun started = new StartedRun(run, now(), nodes);
		startedRuns.put(run, started);
		addWrites(run, tenant.get(), () -> {
			started.writeAt(now());
			return started.write(runs);
		}).start();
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
			if (end.acceptedFailure()) {
				// Before the end of the node, so that an end of the run between the 2 calls never sees only the end.
				started.failureIsAccepted(end.alias());
			}
			started.nodeEnded(end.alias(), switch (end.state()) {
				case DONE -> NodeState.DONE;
				case FAILED -> NodeState.FAILED;
				case STOPPED -> NodeState.STOPPED;
			}, end.statusCode(), end.branch(), now());
		}
	}

	/**
	 * Ends the run at this moment. A run that never started is failed or stopped, with its errors and with each node as not
	 * started. This is also a run whose latest start time came after its turn.
	 */
	@Override
	public void runEnded(RunEndReport end) {
		Instant endedAt = now();
		List<RunError> errors = end.errors().stream().map(RunError::of).toList();
		RunState state = switch (end.state()) {
			case COMPLETED -> RunState.COMPLETED;
			case FAILED -> RunState.FAILED;
			case STOPPED -> RunState.STOPPED;
		};
		StartedRun started = startedRuns.remove(end.run());
		Optional<TenantId> tenant = openRuns.remove(end.run());
		if (started != null) {
			// Before the end: directly after it, the watch can write it, and then the memory has these writes no more.
			RunWrites writes = openWrites.get(end.run());
			started.end(state, endedAt, errors);
			writes.start();
			return;
		}
		tenant.ifPresent(known -> addWrites(end.run(), known, () -> {
			runs.endWaiting(end.run(), state, endedAt, errors, end.nodes());
			return true;
		}).start());
	}

	/** @return a copy with the run ID of each run whose run record can need a later write, by the tenant of the run */
	Map<TenantId, Set<String>> runsWithOpenWrites() {
		Map<TenantId, Set<String>> byTenant = new HashMap<>();
		openWrites.forEach((run, writes) -> byTenant.computeIfAbsent(writes.tenant(), _ -> new HashSet<>()).add(run));
		return byTenant;
	}

	/** @return the run ID of each started run that did not end, and that is cut off from its run record */
	Set<String> cutOffRuns() {
		Instant now = now();
		return startedRuns.entrySet()
			.stream()
			.filter(run -> run.getValue().isCutOffAt(now))
			.map(Map.Entry::getKey)
			.collect(Collectors.toUnmodifiableSet());
	}

	/**
	 * Writes the changes that are not in the run records of the tenant yet, 1 run after the other. An open run without a
	 * change gets a sign of life when its last one is old. The call can wait for the database for a long time. It leaves out a
	 * run with an open write, and it throws no failure of a write.
	 *
	 * @return the run ID of each run without a failed and without an open write, also of a run that needed no write
	 */
	Set<String> writeChangesOf(TenantId tenant) {
		Set<String> written = new HashSet<>();
		openWrites.forEach((run, writes) -> {
			if (writes.tenant().equals(tenant) && writes.writeNow()) {
				written.add(run);
			}
		});
		return written;
	}

	/**
	 * Keeps that the run records are up to date. A run without a change sends nothing to the database, so only the caller
	 * knows if its database works.
	 *
	 * @param runs    the runs that {@link #writeChangesOf} gave, after a later question that the database answered
	 * @param askedAt the time {@link #now} before the writes, and not the one of the answer: an answer that comes after a
	 *                long wait does not show that the database works now
	 */
	void keepUpToDate(Set<String> runs, Instant askedAt) {
		runs.stream().map(startedRuns::get).filter(Objects::nonNull).forEach(run -> run.keepUpToDate(askedAt));
	}

	/** @param write gives {@code true} when the run record needs no later write, so the memory forgets its writes */
	private RunWrites addWrites(String run, TenantId tenant, BooleanSupplier write) {
		RunWrites writes = new RunWrites(run, tenant, tenantRunner, writeThreads, () -> {
			if (write.getAsBoolean()) {
				openWrites.remove(run);
				ends.endIsStored();
			}
		});
		openWrites.put(run, writes);
		return writes;
	}

	/** @return the time in the precision of the database */
	Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MILLIS);
	}

}
