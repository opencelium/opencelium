package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.CurrentTenant;

/**
 * Keeps the run records of the runs of this process up to date, for the watch of the feature {@code dispatch}. A run has
 * work for the watch from its turn until its end is in the database: while it waits for the engine, after its start, and
 * also after its end when the database did not accept the write of the end.
 */
@Service
public class OpenRunRecords {

	private final EngineReports reports;

	private final OpenRuns openRuns;

	private final RunRepository runs;

	private final CurrentTenant currentTenant;

	/** The time of the last signs of life of the waiting runs, for each tenant that has such a run. */
	private final Map<TenantId, Instant> signsOfWaitingRuns = new ConcurrentHashMap<>();

	OpenRunRecords(EngineReports reports, OpenRuns openRuns, RunRepository runs, CurrentTenant currentTenant) {
		this.reports = reports;
		this.openRuns = openRuns;
		this.runs = runs;
		this.currentTenant = currentTenant;
	}

	/**
	 * Gives the tenants for which the watch has work. The answer comes from the memory of this process, so the call never
	 * waits for the database, and it needs no current tenant.
	 *
	 * @return each tenant with 1 open run or more in this process, and each tenant with a run that ended and whose end is not
	 *         in the database yet; a copy, which a later change of the runs does not change
	 */
	public Set<TenantId> tenants() {
		Set<TenantId> tenants = new HashSet<>(openRuns.byTenant().keySet());
		tenants.addAll(reports.runsWithOpenWrites().keySet());
		return tenants;
	}

	/**
	 * Writes each change that is not in the run records of the current tenant yet, and reads the stops of its open runs. A
	 * change is the start of a run, a state of a node, or the end of a run. A started run without a change gets a sign of life
	 * when its last one is old, so that no read shows it as a run of a lost process. The call tries a write again that the
	 * database did not accept before, also for a run that ended. Only the runs of this process count. The call can wait for
	 * the database for a long time.
	 * <p>
	 * A failed write of 1 run stops neither the writes of the other runs nor the read of the stops. The next call tries it
	 * again.
	 *
	 * @return the run ID of each open run whose run record has a stop, also when an earlier call gave it already
	 */
	public Set<String> writeStatesAndFindStops() {
		TenantId tenant = currentTenant.get();
		Instant askedAt = reports.now();
		Set<String> written = reports.writeChangesOf(tenant);
		Set<String> open = openRuns.byTenant().getOrDefault(tenant, Set.of());
		if (open.isEmpty()) {
			return Set.of();
		}
		Set<String> stopped = runs.findStopped(open);
		reports.keepUpToDate(written, askedAt);
		return stopped;
	}

	/**
	 * Writes a sign of life for each run of the current tenant that waits after its turn, when the last ones are old. So no
	 * read shows such a run as one of a lost process, however long the engine needs for it. 1 write is for all these runs
	 * together. The call can wait for the database for a long time, and it throws a failure of the write. The next call then
	 * tries it again.
	 * <p>
	 * This is no part of {@link #writeStatesAndFindStops}, so that a failure of this write has no effect on the started runs
	 * and on the stops.
	 */
	public void writeSignsOfWaitingRuns() {
		TenantId tenant = currentTenant.get();
		Set<String> waiting = openRuns.withoutAStart(tenant);
		if (waiting.isEmpty()) {
			signsOfWaitingRuns.remove(tenant);
			return;
		}
		Instant now = reports.now();
		if (isASignDue(signsOfWaitingRuns.get(tenant), now)) {
			runs.keepSignsOfWaitingRuns(waiting);
			signsOfWaitingRuns.put(tenant, now);
		}
	}

	/** A last time after this moment is the one of a clock that went back, and nobody knows how old the signs are then. */
	private static boolean isASignDue(Instant last, Instant now) {
		return last == null || last.isAfter(now) || !now.isBefore(last.plus(SignOfLife.INTERVAL));
	}

	/**
	 * Writes each change that is not in the run records of the current tenant yet, as {@link #writeStatesAndFindStops} does,
	 * but reads no stops. It is for the end of the process, after which no stop has an effect. The call throws no failure of a
	 * write, and it can wait for the database for a long time.
	 */
	public void writeStates() {
		reports.writeChangesOf(currentTenant.get());
	}

	/**
	 * Gives the started runs of this process whose run records can need 1 more write, also when a write of another thread is
	 * open now. After the end of all runs, these are the runs whose end is not in the database yet. The answer comes from the
	 * memory of this process, so the call never waits for a database, and it needs no current tenant.
	 *
	 * @return the run IDs by the tenant of the run, without a tenant that has none; a copy, which a later write does not
	 *         change
	 */
	public Map<TenantId, Set<String>> findUnwrittenRuns() {
		return reports.runsWithOpenWrites();
	}

	/**
	 * Finds the started runs that are cut off from their run records, so that the watch can stop them. Such a run must send
	 * no new request, because its run record shows a failed run now or soon:
	 * <ul>
	 * <li>The run record was not up to date for 4 minutes. It is up to date after each write that it took. A run that needs no
	 * write is up to date too, while the database answers the read of the stops. The time counts for each run apart, from its
	 * start on. So a database that does not answer cuts off each run of its tenant, and a run whose own write always fails
	 * cuts off only itself.</li>
	 * <li>The run record refused a write, because the run has an end there. This is the case when the process wrote no sign
	 * of life for 6 minutes, for example because the machine slept.</li>
	 * </ul>
	 * A run that waits for the engine is not one of them. The answer comes from the memory of this process, so the call never
	 * waits for a database, and it needs no current tenant.
	 *
	 * @return the run ID of each such run of this process that did not end, of all tenants, also when an earlier call gave it
	 *         already
	 */
	public Set<String> findCutOffRuns() {
		return reports.cutOffRuns();
	}

}
