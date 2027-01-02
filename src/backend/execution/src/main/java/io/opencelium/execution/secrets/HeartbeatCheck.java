package io.opencelium.execution.secrets;

import java.util.Optional;

import io.opencelium.common.transport.Heartbeat;

public final class HeartbeatCheck {

	private HeartbeatCheck() {
	}

	public static Optional<Heartbeat> heartbeatIn(byte[] message) {
		throw new UnsupportedOperationException();
	}

}
