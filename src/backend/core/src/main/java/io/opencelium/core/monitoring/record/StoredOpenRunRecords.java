package io.opencelium.core.monitoring.record;

import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.monitoring.OpenRunRecords;
import io.opencelium.core.tenant.CurrentTenant;

@Service
class StoredOpenRunRecords implements OpenRunRecords {

	private final EngineReports reports;

	private final OpenRuns openRuns;

	private final RunRepository runs;

	private final CurrentTenant currentTenant;

	private final Map<TenantId, Instant> signsOfWaitingRuns = new ConcurrentHashMap<>();

	StoredOpenRunRecords(EngineReports reports, OpenRuns openRuns, RunRepository runs, CurrentTenant currentTenant) {
		this.reports = reports;
		this.openRuns = openRuns;
		this.runs = runs;
		this.currentTenant = currentTenant;
	}

	@Override
	public Set<TenantId> tenants() {
		Set<TenantId> tenants = new HashSet<>(openRuns.byTenant().keySet());
		tenants.addAll(reports.runsWithOpenWrites().keySet());
		return tenants;
	}

	@Override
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

	@Override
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

	@Override
	public void forget(String run) {
		openRuns.remove(run);
		reports.forget(run);
	}

	@Override
	public void writeStates() {
		reports.writeChangesOf(currentTenant.get());
	}

	@Override
	public Map<TenantId, Set<String>> findUnwrittenRuns() {
		return reports.runsWithOpenWrites();
	}

	@Override
	public Map<TenantId, Set<String>> findUnwrittenEnds() {
		return reports.runsWithAnUnwrittenEnd();
	}

	@Override
	public Set<String> findCutOffRuns() {
		return reports.cutOffRuns();
	}

}
