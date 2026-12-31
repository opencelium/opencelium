package io.opencelium.execution.engine.limits;

import java.time.InstantSource;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;

/// Only 1 object for each process, because the requests of all its runs count together.
@Component
public final class ConnectorCounts {

	private final LongSupplier nanoTime;

	private final InstantSource clock;

	private final ConcurrentHashMap<Key, ConnectorCount> counts = new ConcurrentHashMap<>();

	/// The clock bean is optional, because the worker application has none.
	@Autowired
	public ConnectorCounts(ObjectProvider<InstantSource> clock) {
		this(System::nanoTime, clock.getIfAvailable(InstantSource::system));
	}

	public ConnectorCounts(LongSupplier nanoTime, InstantSource clock) {
		this.nanoTime = nanoTime;
		this.clock = clock;
	}

	/// Ask for it before each request and do not keep it: a run could else count with an object that the start of another
	/// run removed.
	public ConnectorCount of(TenantId tenant, String connector) {
		return counts.compute(new Key(tenant, connector), (_, existing) -> {
			ConnectorCount count = existing == null ? new ConnectorCount(nanoTime, clock) : existing;
			// In the same atomic step as a removal, so that no removal comes between this call and the next request.
			count.stay();
			return count;
		});
	}

	/// Call it at each start of a run, because nothing else removes a count.
	public void removeTheOldCounts() {
		counts.keySet().forEach(key -> counts.computeIfPresent(key, (_, count) -> count.isOld() ? null : count));
	}

	private record Key(TenantId tenant, String connector) {

	}

}
