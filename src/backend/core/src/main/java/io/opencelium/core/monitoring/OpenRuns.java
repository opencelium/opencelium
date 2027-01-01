package io.opencelium.core.monitoring;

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

	void add(String run, TenantId tenant) {
		add(run, tenant, null);
	}

	/** {@code givenEnd} is the time of the end of a run that gets no work in this process. */
	void add(String run, TenantId tenant, @Nullable Instant givenEnd) {
		runs.put(run, new OpenRun(tenant, false, givenEnd));
	}

	void add(String run, TenantId tenant, Duration longestDowntime, @Nullable Instant givenEnd) {
		throw new UnsupportedOperationException();
	}

	Optional<Instant> givenEndOf(String run) {
		return Optional.ofNullable(runs.get(run)).map(OpenRun::givenEnd);
	}

	Optional<TenantId> start(String run) {
		return Optional
			.ofNullable(runs.computeIfPresent(run,
					(_, waiting) -> new OpenRun(waiting.tenant(), true, waiting.givenEnd())))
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

	private record OpenRun(TenantId tenant, boolean started, @Nullable Instant givenEnd) {

	}

}
