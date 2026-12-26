package io.opencelium.core.monitoring;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;

/**
 * Knows the tenant of each run that an engine of this process has and that did not start yet. The engine reports a change
 * of a run on the thread of the run, which has no current tenant, and a report names only the run. So the tenant comes from
 * the start request of the run, and no report can choose one.
 * <p>
 * The first report on a run takes the run out of the object: the start of its flow, or an end before that. The engine
 * starts no flow at the latest start time or later. So a run that is still in the object after this time never started. It
 * is failed then, and no report changes it any more, so the object forgets it at the next start of a run. Thus the memory
 * has only the runs of the last wait time.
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
	 * Marks a run as started. The object then keeps it until {@link #remove}, also after its latest start time, which is no
	 * limit for a run that started.
	 *
	 * @param run the run ID
	 * @return the tenant of the run; empty for a run that this process does not know, or not any more
	 */
	Optional<TenantId> start(String run) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Gives the runs that an engine of this process has: each one that waits for its start and each one that started.
	 *
	 * @return the run IDs of each tenant with 1 run or more; a copy, which a later change of the runs does not change
	 */
	Map<TenantId, Set<String>> byTenant() {
		throw new UnsupportedOperationException();
	}

	/**
	 * Forgets a run at the start of its flow, or at an end before that.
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
