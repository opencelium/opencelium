package io.opencelium.core.monitoring;

import java.util.Set;

import io.opencelium.common.tenant.TenantId;

/**
 * Keeps the run records of the runs of this process up to date, for the watch of the feature {@code dispatch}. A run has
 * work for the watch until its end is in the database: while it waits for its start, after its start, and also after its
 * end when the database did not accept the write of the end.
 */
public class OpenRunRecords {

	/**
	 * Gives the tenants for which the watch has work. The answer comes from the memory of this process, so the call never
	 * waits for the database, and it needs no current tenant.
	 *
	 * @return each tenant with 1 open run or more in this process, and each tenant with a run that ended and whose end is not
	 *         in the database yet; a copy, which a later change of the runs does not change
	 */
	public Set<TenantId> tenants() {
		throw new UnsupportedOperationException();
	}

	/**
	 * Writes each change that is not in the run records of the current tenant yet, and reads the stops of its open runs. A
	 * change is the start of a run, a state of a node, or the end of a run. The call tries a write again that the database did
	 * not accept before, also for a run that ended. Only the runs of this process count. The call can wait for the database
	 * for a long time.
	 *
	 * @return the run ID of each open run whose run record has a stop, also when an earlier call gave it already
	 */
	public Set<String> writeStatesAndFindStops() {
		throw new UnsupportedOperationException();
	}

}
