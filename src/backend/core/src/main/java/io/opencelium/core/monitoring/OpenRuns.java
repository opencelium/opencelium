package io.opencelium.core.monitoring;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;

/**
 * Knows the tenant of each run that an engine of this process has. The engine reports the end of a run on the thread of
 * the run, which has no current tenant, and a report names only the run. So the tenant comes from the start of the run, and
 * no report can choose one.
 * <p>
 * The object forgets a run at the report of its end, and each other run after its latest start time: a run that still waits
 * is failed then, and no report changes it any more. Thus the memory has only the runs of the last wait time.
 */
@Component
final class OpenRuns {

	private final Clock clock;

	private final Map<String, OpenRun> runs = new ConcurrentHashMap<>();

	OpenRuns(Clock clock) {
		this.clock = clock;
	}

	/**
	 * Keeps a run that waits for its start, before an engine gets it.
	 *
	 * @param run         the run ID
	 * @param tenant      the tenant of the run record
	 * @param startBefore the latest start time
	 */
	void add(String run, TenantId tenant, Instant startBefore) {
		Instant now = clock.instant();
		runs.values().removeIf(other -> !now.isBefore(other.startBefore()));
		runs.put(run, new OpenRun(tenant, startBefore));
	}

	/**
	 * Forgets a run at its end.
	 *
	 * @param run the run ID
	 * @return the tenant of the run; empty for a run that this process does not know, or not any more
	 */
	Optional<TenantId> remove(String run) {
		return Optional.ofNullable(runs.remove(run)).map(OpenRun::tenant);
	}

	/**
	 * @param tenant      the tenant of the run record
	 * @param startBefore the latest start time
	 */
	private record OpenRun(TenantId tenant, Instant startBefore) {

	}

}
