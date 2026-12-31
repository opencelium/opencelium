package io.opencelium.execution.engine.limits;

import java.util.function.LongSupplier;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.connector.ConnectorLimits;

/// The requests of 1 connector, from all runs of the process.
public final class ConnectorCount {

	ConnectorCount(LongSupplier nanoTime) {
		throw new UnsupportedOperationException();
	}

	/// The request gets the last place in the sequence of the requests that wait, also when its run has no limits.
	public CountedRequest join(@Nullable ConnectorLimits ofTheRun) {
		throw new UnsupportedOperationException();
	}

}
