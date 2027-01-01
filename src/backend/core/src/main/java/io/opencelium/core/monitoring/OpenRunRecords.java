package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.CurrentTenant;

@Service
public class OpenRunRecords {

	private final EngineReports reports;

	private final OpenRuns openRuns;

	private final RunRepository runs;

	private final CurrentTenant currentTenant;

	private final Map<TenantId, Instant> signsOfWaitingRuns = new ConcurrentHashMap<>();

	OpenRunRecords(EngineReports reports, OpenRuns openRuns, RunRepository runs, CurrentTenant currentTenant) {
		this.reports = reports;
		this.openRuns = openRuns;
		this.runs = runs;
		this.currentTenant = currentTenant;
	}

	public Set<TenantId> tenants() {
		Set<TenantId> tenants = new HashSet<>(openRuns.byTenant().keySet());
		tenants.addAll(reports.runsWithOpenWrites().keySet());
		return tenants;
	}

	public Set<String> writeStatesAndFindStops() {
		TenantId tenant = currentTenant.get();
		// Before the writes: an answer after a long wait does not show that the database works now.
		Instant askedAt = reports.now();
		Set<String> written = reports.writeChangesOf(tenant);
		Set<String> open = openRuns.byTenant().getOrDefault(tenant, Set.of());
		if (open.isEmpty()) {
			return Set.of();
		}
		Set<String> stopped = runs.findStopped(open);
		// Only after the answer of the read: a run without a change has no other sign that its database works.
		reports.keepUpToDate(written, askedAt);
		return stopped;
	}

	/**
	 * Without these signs, a read shows a run that waits long for the engine as failed. Not a part of
	 * {@link #writeStatesAndFindStops}: a failure here must have no effect on the started runs and on the stops.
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

	/** A last time after this moment comes from a clock that went back, and nobody knows then how old the signs are. */
	private static boolean isASignDue(Instant last, Instant now) {
		return last == null || last.isAfter(now) || !now.isBefore(last.plus(SignOfLife.INTERVAL));
	}

	/** For a run that gets its end without the engine: the memory keeps nothing of it. */
	public void forget(String run) {
		openRuns.remove(run);
		reports.forget(run);
	}

	public void writeStates() {
		reports.writeChangesOf(currentTenant.get());
	}

	public Map<TenantId, Set<String>> findUnwrittenRuns() {
		return reports.runsWithOpenWrites();
	}

	/** Without the runs that continue after the next start: the engine then gives their states again. */
	public Map<TenantId, Set<String>> findUnwrittenEnds() {
		return reports.runsWithAnUnwrittenEnd();
	}

	/** The run record of such a run shows a failed run now or soon, so the run must send no new request. */
	public Set<String> findCutOffRuns() {
		return reports.cutOffRuns();
	}

}
