package io.opencelium.execution.testsupport.fixture;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

import io.opencelium.common.transport.Heartbeat;
import io.opencelium.common.transport.HeartbeatMessage;
import io.opencelium.common.transport.WorkerPublicKeys;

/// A heartbeat as a reader of the broker finds it: only the JSON text counts.
public record ReceivedHeartbeat(Heartbeat heartbeat, byte[] signature) {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	public static ReceivedHeartbeat of(byte[] message) {
		try {
			JsonNode json = JSON.readTree(message);
			return new ReceivedHeartbeat(
					new Heartbeat(json.required("name").textValue(), json.required("version").textValue(),
							new WorkerPublicKeys(json.required("encryptionKey").binaryValue(),
									json.required("signatureKey").binaryValue()),
							json.required("number").longValue(), json.path("coreId").textValue()),
					json.required("signature").binaryValue());
		}
		catch (IOException ex) {
			throw new UncheckedIOException("The message is no heartbeat.", ex);
		}
	}

	/// The bytes that the signature of a heartbeat with these fields covers.
	public byte[] signedBytes() {
		AtomicReference<byte[]> signed = new AtomicReference<>();
		HeartbeatMessage.write(heartbeat, bytes -> {
			signed.set(bytes.clone());
			return signature;
		});
		return signed.get();
	}

}
