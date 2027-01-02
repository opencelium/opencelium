package io.opencelium.core.monitoring.record;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;

/**
 * A report of the engine names only the run, and its thread can have no current tenant. So the tenant comes from the
 * turn, and no report can choose one.
 */
@Component
final class OpenRuns {

	private final Map<String, OpenRun> runs = new ConcurrentHashMap<>();

	/**
	 * The saved runs of this process that wait for the engine, which alone has the states of their nodes: core writes no
	 * calculated end of them, also after their longest downtime.
	 */
	private final Set<String> savedRuns = ConcurrentHashMap.newKeySet();

	/** {@code givenEnd} is the time of the end of a run that gets no work in this process. */
	void add(String run, TenantId tenant, Duration longestDowntime, @Nullable Instant givenEnd) {
		runs.put(run, new OpenRun(tenant, false, longestDowntime, givenEnd));
	}

	Optional<Instant> givenEndOf(String run) {
		return Optional.ofNullable(runs.get(run)).map(OpenRun::givenEnd);
	}

	Optional<Duration> longestDowntimeOf(String run) {
		return Optional.ofNullable(runs.get(run)).map(OpenRun::longestDowntime);
	}

	boolean has(String run) {
		return runs.containsKey(run);
	}

	void keepSavedRuns(Set<String> saved) {
		savedRuns.addAll(saved);
	}

	boolean isASavedRun(String run) {
		return savedRuns.contains(run);
	}

	void forgetSavedRun(String run) {
		savedRuns.remove(run);
	}

	Optional<TenantId> start(String run) {
		return Optional
			.ofNullable(runs.computeIfPresent(run,
					(_, waiting) -> new OpenRun(waiting.tenant(), true, waiting.longestDowntime(), waiting.givenEnd())))
			.map(OpenRun::tenant);
	}

	Map<TenantId, Set<String>> byTenant() {
		Map<TenantId, Set<String>> byTenant = new HashMap<>();
		runs.forEach((run, open) -> byTenant.computeIfAbsent(open.tenant(), _ -> new HashSet<>()).add(run));
		return byTenant;
	}

	Set<String> withoutAStart(TenantId tenant) {
		return runs.entrySet()
			.stream()
			.filter(run -> !run.getValue().started() && run.getValue().tenant().equals(tenant))
			.map(Map.Entry::getKey)
			.collect(Collectors.toUnmodifiableSet());
	}

	Optional<TenantId> remove(String run) {
		return Optional.ofNullable(runs.remove(run)).map(OpenRun::tenant);
	}

	private record OpenRun(TenantId tenant, boolean started, Duration longestDowntime, @Nullable Instant givenEnd) {

	}

}
