package io.opencelium.core.monitoring;

import java.util.Map;
import java.util.Set;

import io.opencelium.common.tenant.TenantId;

public interface OpenRunRecords {

	Set<TenantId> tenants();

	Set<String> writeStatesAndFindStops();

	/**
	 * Without these signs, a read shows a run that waits long for the engine as failed. Not a part of
	 * {@link #writeStatesAndFindStops}: a failure here must have no effect on the started runs and on the stops.
	 */
	void writeSignsOfWaitingRuns();

	/** For a run that gets its end without the engine: the memory keeps nothing of it. */
	void forget(String run);

	void writeStates();

	Map<TenantId, Set<String>> findUnwrittenRuns();

	/** Without the runs that continue after the next start: the engine then gives their states again. */
	Map<TenantId, Set<String>> findUnwrittenEnds();

	/** The run record of such a run shows a failed run now or soon, so the run must send no new request. */
	Set<String> findCutOffRuns();

}
