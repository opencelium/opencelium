package io.opencelium.core.monitoring.record;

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
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.CurrentRounds;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.NodeEndState;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;
import io.opencelium.core.monitoring.NodeState;
import io.opencelium.core.monitoring.RunEndListener;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.monitoring.RunState;
import io.opencelium.core.tenant.TenantRunner;

/**
 * Except for a refused job message, no report waits for the database: the call can come on a thread of the run, and a
 * run must not wait for a database that does not answer.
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

	private final Map<String, StartedRun> startedRuns = new ConcurrentHashMap<>();

	private final Map<String, RunWrites> openWrites = new ConcurrentHashMap<>();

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
	 * The signature possibly did not prove the run ID. So this report changes only a run of the current tenant, which
	 * is the tenant of the turn while the engine runs in this process. Without a successful write, the run can be one
	 * of another tenant, so the memory keeps it.
	 */
	@Override
	public void jobMessageRefused(String run) {
		if (runs.failWaiting(run, now(), List.of(JOB_MESSAGE_REFUSED))) {
			openRuns.remove(run);
		}
	}

	@Override
	public void runStarted(String run, List<String> nodes, @Nullable Instant at) {
		Optional<TenantId> tenant = openRuns.start(run);
		if (tenant.isEmpty()) {
			log.warn("The engine started the run " + run + ", but this process does not know it, or not any more. Its run"
					+ " record does not show the start and the end.");
			return;
		}
		StartedRun started = new StartedRun(run, timeOf(at), nodes, openRuns.longestDowntimeOf(run).orElseThrow());
		// A run that continues started long ago. Without this, the watch stops it at once as cut off.
		started.keepUpToDate(now());
		startedRuns.put(run, started);
		addWrites(run, tenant.get(), () -> {
			started.writeAt(now());
			return started.write(runs);
		}).start();
	}

	@Override
	public void nodeStarted(String run, String alias, CurrentRounds rounds, @Nullable Instant at) {
		StartedRun started = startedRuns.get(run);
		if (started == null) {
			return;
		}
		if (rounds.outermostLoop() == null) {
			started.nodeStarted(alias, timeOf(at));
		}
		else {
			started.executionStarted(alias, rounds.outermostLoop(), timeOf(at));
		}
	}

	@Override
	public void loopHasRounds(String run, String loop, CurrentRounds rounds, int number) {
		StartedRun started = startedRuns.get(run);
		if (started != null) {
			started.loopHasRounds(loop, number);
		}
	}

	@Override
	public void roundEnded(String run, String loop, CurrentRounds rounds) {
		StartedRun started = startedRuns.get(run);
		if (started != null) {
			started.roundEnded(loop);
		}
	}

	@Override
	public void nodeEnded(NodeEndReport end, @Nullable Instant at) {
		StartedRun started = startedRuns.get(end.run());
		if (started == null) {
			return;
		}
		String outermostLoop = end.rounds().outermostLoop();
		if (outermostLoop == null) {
			started.nodeEnded(end.alias(), stateOf(end.state()), end.statusCode(), end.branch(), end.repeats(),
					end.requests(), timeOf(at));
		}
		else {
			started.executionEnded(end.alias(), outermostLoop, stateOf(end.state()), end.repeats(), end.requests(),
					timeOf(at));
		}
	}

	private static NodeState stateOf(NodeEndState end) {
		return switch (end) {
			case DONE -> NodeState.DONE;
			case FAILED -> NodeState.FAILED;
			case STOPPED -> NodeState.STOPPED;
		};
	}

	@Override
	public void runEnded(RunEndReport end) {
		Instant endedAt = openRuns.givenEndOf(end.run()).orElseGet(this::now);
		List<RunError> errors = errorsOf(end.errors());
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
			started.end(state, endedAt, errors, errorsOf(end.acceptedErrors()));
			writes.start();
			return;
		}
		tenant.ifPresent(known -> addWrites(end.run(), known, () -> {
			runs.endWaiting(end.run(), state, endedAt, errors, end.nodes());
			return true;
		}).start());
	}

	private static List<RunError> errorsOf(List<ReportedError> reported) {
		return reported.stream().map(RunError::of).toList();
	}

	Map<TenantId, Set<String>> runsWithOpenWrites() {
		return openWritesOf(_ -> true);
	}

	/** A started run stays in {@link #startedRuns} until its end. */
	Map<TenantId, Set<String>> runsWithAnUnwrittenEnd() {
		return openWritesOf(run -> !startedRuns.containsKey(run));
	}

	private Map<TenantId, Set<String>> openWritesOf(Predicate<String> runs) {
		Map<TenantId, Set<String>> byTenant = new HashMap<>();
		openWrites.forEach((run, writes) -> {
			if (runs.test(run)) {
				byTenant.computeIfAbsent(writes.tenant(), _ -> new HashSet<>()).add(run);
			}
		});
		return byTenant;
	}

	Set<String> cutOffRuns() {
		Instant now = now();
		return startedRuns.entrySet()
			.stream()
			.filter(run -> run.getValue().isCutOffAt(now))
			.map(Map.Entry::getKey)
			.collect(Collectors.toUnmodifiableSet());
	}

	Set<String> writeChangesOf(TenantId tenant) {
		Set<String> written = new HashSet<>();
		openWrites.forEach((run, writes) -> {
			if (writes.tenant().equals(tenant) && writes.writeNow()) {
				written.add(run);
			}
		});
		return written;
	}

	void keepUpToDate(Set<String> runs, Instant askedAt) {
		runs.stream().map(startedRuns::get).filter(Objects::nonNull).forEach(run -> run.keepUpToDate(askedAt));
	}

	/** For a run that gets its end without the engine. A write that is open now changes no run that ended. */
	void forget(String run) {
		startedRuns.remove(run);
		openWrites.remove(run);
	}

	private RunWrites addWrites(String run, TenantId tenant, BooleanSupplier write) {
		RunWrites writes = new RunWrites(run, tenant, tenantRunner, writeThreads, () -> {
			if (write.getAsBoolean()) {
				// Before the removal, so that the planned stop, which waits for the open writes, waits for this call too.
				ends.endIsStored(run);
				openRuns.forgetSavedRun(run);
				openWrites.remove(run);
			}
		});
		openWrites.put(run, writes);
		return writes;
	}

	Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MILLIS);
	}

	private Instant timeOf(@Nullable Instant at) {
		return at == null ? now() : at;
	}

}
