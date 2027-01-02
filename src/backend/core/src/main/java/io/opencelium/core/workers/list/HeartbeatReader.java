package io.opencelium.core.workers.list;

import java.util.function.Consumer;

import io.opencelium.common.transport.Heartbeat;

final class HeartbeatReader {

	private final Consumer<Heartbeat> workers;

	HeartbeatReader(Consumer<Heartbeat> workers) {
		this.workers = workers;
	}

	void read(byte[] message) {
		throw new UnsupportedOperationException();
	}

}
