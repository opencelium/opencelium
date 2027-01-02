package io.opencelium.common.transport;

import java.util.function.Function;

public final class HeartbeatMessage {

	private HeartbeatMessage() {
	}

	/// The signer gets the bytes that the proof covers, and it gives their signature.
	public static byte[] write(Heartbeat heartbeat, Function<byte[], byte[]> signer) {
		throw new UnsupportedOperationException();
	}

}
