package io.opencelium.execution.engine.limits;

import java.util.function.LongSupplier;

import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;

/// Only 1 object for each process, because the requests of all its runs count together.
@Component
public final class ConnectorCounts {

	private final LongSupplier nanoTime;

	public ConnectorCounts() {
		this(System::nanoTime);
	}

	public ConnectorCounts(LongSupplier nanoTime) {
		this.nanoTime = nanoTime;
	}

	/// Ask for it before each request and do not keep it: a run could else count with an object that the start of another
	/// run removed.
	public ConnectorCount of(TenantId tenant, String connector) {
		throw new UnsupportedOperationException();
	}

	/// Call it at each start of a run, because nothing else removes a count.
	public void removeTheOldCounts() {
		throw new UnsupportedOperationException();
	}

}
