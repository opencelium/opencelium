package io.opencelium.core.monitoring;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;

/**
 * Knows the tenant of each run that an engine of this process has, from the wait for its start to its end. The engine
 * reports a change of a run on the thread of the run, which has no current tenant, and a report names only the run. So the
 * tenant comes from the start request of the run, and no report can choose one.
 * <p>
 * The report of the end takes the run out of the object. The engine starts no flow at the latest start time or later, and it
 * gives no report then. So a run that did not start at this time is failed, and it is no open run any more. The object
 * forgets it at the next start of a run. Thus the memory has only the started runs and the waiting runs of the last wait
 * time.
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
		runs.values().removeIf(other -> !other.isOpenAt(now));
		runs.put(run, new OpenRun(tenant, startBefore, false));
	}

	/**
	 * Marks a run as started. The object then keeps it until {@link #remove}, also after its latest start time, which is no
	 * limit for a run that started.
	 *
	 * @param run the run ID
	 * @return the tenant of the run; empty for a run that this process does not know, or not any more
	 */
	Optional<TenantId> start(String run) {
		return Optional.ofNullable(runs.computeIfPresent(run, (_, waiting) -> waiting.start())).map(OpenRun::tenant);
	}

	/**
	 * Gives the runs that an engine of this process has: each one that waits for its start and each one that started. A run
	 * that did not start at its latest start time is not one of them.
	 *
	 * @return the run IDs of each tenant with 1 run or more; a copy, which a later change of the runs does not change
	 */
	Map<TenantId, Set<String>> byTenant() {
		Instant now = clock.instant();
		Map<TenantId, Set<String>> byTenant = new HashMap<>();
		runs.forEach((run, open) -> {
			if (open.isOpenAt(now)) {
				byTenant.computeIfAbsent(open.tenant(), _ -> new HashSet<>()).add(run);
			}
		});
		return byTenant;
	}

	/**
	 * Forgets a run at its end, also at an end before the start of its flow.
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
	 * @param started     {@code true} for a run whose flow started; the latest start time is no limit for it
	 */
	private record OpenRun(TenantId tenant, Instant startBefore, boolean started) {

		OpenRun start() {
			return new OpenRun(tenant, startBefore, true);
		}

		boolean isOpenAt(Instant now) {
			return started || now.isBefore(startBefore);
		}

	}

}
