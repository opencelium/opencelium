package io.opencelium.core.monitoring;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;

/**
 * Knows the tenant of each run of this process, from its turn to its end. The engine reports a change of a run on the thread
 * of the run, which has no current tenant, and a report names only the run. So the tenant comes from the turn of the run,
 * and no report can choose one.
 * <p>
 * The report of the end takes the run out of the object, and so does a failure at the turn, because the engine never gets
 * such a run. No time takes a run out, also not its latest start time: the engine reports the end of each run that it gets.
 * Only bytes that name no run give no report, and the transport gives the bytes of core unchanged.
 */
@Component
final class OpenRuns {

	private final Map<String, OpenRun> runs = new ConcurrentHashMap<>();

	/**
	 * Keeps a run that got its turn, before an engine gets it.
	 *
	 * @param run    the run ID
	 * @param tenant the tenant of the run record
	 */
	void add(String run, TenantId tenant) {
		runs.put(run, new OpenRun(tenant, false));
	}

	/**
	 * Marks a run as started.
	 *
	 * @param run the run ID
	 * @return the tenant of the run; empty for a run that this process does not know, or not any more
	 */
	Optional<TenantId> start(String run) {
		return Optional.ofNullable(runs.computeIfPresent(run, (_, waiting) -> new OpenRun(waiting.tenant(), true)))
			.map(OpenRun::tenant);
	}

	/**
	 * Gives the runs of this process: each one that waits for the engine after its turn and each one that started.
	 *
	 * @return the run IDs of each tenant with 1 run or more; a copy, which a later change of the runs does not change
	 */
	Map<TenantId, Set<String>> byTenant() {
		Map<TenantId, Set<String>> byTenant = new HashMap<>();
		runs.forEach((run, open) -> byTenant.computeIfAbsent(open.tenant(), _ -> new HashSet<>()).add(run));
		return byTenant;
	}

	/**
	 * Gives the runs that got their turn and whose flow did not start yet. No report of the engine writes their run records.
	 *
	 * @param tenant the tenant of the run records
	 * @return the run IDs; a copy, which a later change of the runs does not change
	 */
	Set<String> withoutAStart(TenantId tenant) {
		return runs.entrySet()
			.stream()
			.filter(run -> !run.getValue().started() && run.getValue().tenant().equals(tenant))
			.map(Map.Entry::getKey)
			.collect(Collectors.toUnmodifiableSet());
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
	 * @param tenant  the tenant of the run record
	 * @param started {@code true} for a run whose flow started, whose run record gets its writes from the reports
	 */
	private record OpenRun(TenantId tenant, boolean started) {

	}

}
