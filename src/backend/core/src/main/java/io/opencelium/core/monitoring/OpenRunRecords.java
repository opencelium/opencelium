package io.opencelium.core.monitoring;

import java.util.HashSet;
import java.util.Set;

import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.CurrentTenant;

/**
 * Keeps the run records of the runs of this process up to date, for the watch of the feature {@code dispatch}. A run has
 * work for the watch until its end is in the database: while it waits for its start, after its start, and also after its
 * end when the database did not accept the write of the end.
 */
@Service
public class OpenRunRecords {

	private final EngineReports reports;

	private final OpenRuns openRuns;

	private final RunRepository runs;

	private final CurrentTenant currentTenant;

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
		tenants.addAll(reports.tenantsWithOpenWrites());
		return tenants;
	}

	/**
	 * Writes each change that is not in the run records of the current tenant yet, and reads the stops of its open runs. A
	 * change is the start of a run, a state of a node, or the end of a run. The call tries a write again that the database did
	 * not accept before, also for a run that ended. Only the runs of this process count. The call can wait for the database
	 * for a long time.
	 * <p>
	 * A failed write of 1 run stops neither the writes of the other runs nor the read of the stops. The next call tries it
	 * again.
	 *
	 * @return the run ID of each open run whose run record has a stop, also when an earlier call gave it already
	 */
	public Set<String> writeStatesAndFindStops() {
		TenantId tenant = currentTenant.get();
		reports.writeChangesOf(tenant);
		Set<String> open = openRuns.byTenant().getOrDefault(tenant, Set.of());
		return open.isEmpty() ? Set.of() : runs.findStopped(open);
	}

	/**
	 * Finds the started runs that are cut off from their run records, so that the watch can stop them. Such a run must send
	 * no new request, because its run record shows a failed run now or soon:
	 * <ul>
	 * <li>The database of the tenant took no write for 4 minutes. The time counts for each tenant apart, and for a tenant
	 * without an earlier open run from the start of its run.</li>
	 * <li>The run record refused a write, because the run has an end there. This is the case when the process wrote no sign
	 * of life for 6 minutes, for example because the machine slept.</li>
	 * </ul>
	 * A run that waits for its start is not one of them. The answer comes from the memory of this process, so the call never
	 * waits for a database, and it needs no current tenant.
	 *
	 * @return the run ID of each such run of this process that did not end, of all tenants, also when an earlier call gave it
	 *         already
	 */
	public Set<String> findCutOffRuns() {
		throw new UnsupportedOperationException();
	}

}
