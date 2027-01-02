package io.opencelium.execution.heartbeat;

import org.jspecify.annotations.Nullable;

/// The public key of the first core that sent one. Each person with the broker login can send another one later.
public final class KeptCoreKey {

	private final WorkerStateFile state;

	public KeptCoreKey(WorkerStateFile state) {
		this.state = state;
	}

	/// Gets each message for this worker, before any check.
	public void read(byte[] message) {
		throw new UnsupportedOperationException();
	}

	/// `null` while the worker keeps no public key.
	@Nullable String coreId() {
		throw new UnsupportedOperationException();
	}

}
