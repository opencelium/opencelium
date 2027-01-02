package io.opencelium.common.transport;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.function.Function;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

public final class HeartbeatMessage {

	/// A change of the fields needs a new number when a released core knows the old one.
	private static final int FORMAT = 1;

	/// In the signed bytes, so that the signature of another message is never a correct proof of a heartbeat.
	private static final byte[] LABEL = "opencelium-heartbeat".getBytes(StandardCharsets.US_ASCII);

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
		.enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
		.build();

	private HeartbeatMessage() {
	}

	/// The signer gets the bytes that the proof covers, and it gives their signature.
	public static byte[] write(Heartbeat heartbeat, Function<byte[], byte[]> signer) {
		WorkerPublicKeys keys = heartbeat.publicKeys();
		var fields = new Fields(FORMAT, heartbeat.name(), heartbeat.version(), keys.encryptionKey(), keys.signatureKey(),
				heartbeat.number(), signer.apply(signedBytes(heartbeat)));
		try {
			return JSON.writeValueAsBytes(fields);
		}
		catch (JsonProcessingException ex) {
			throw new IllegalStateException("A heartbeat cannot be written as JSON.", ex);
		}
	}

	/// Empty for bytes that do not have the form of a heartbeat. It examines neither the signature nor the rules of a name.
	public static Optional<Signed> read(byte[] message) {
		try {
			return Optional.ofNullable(JSON.readValue(message, Fields.class))
				.filter(fields -> fields.format() == FORMAT && isWholeText(fields.name())
						&& isWholeText(fields.version()))
				.map(HeartbeatMessage::signedIn);
		}
		catch (IOException anotherForm) {
			return Optional.empty();
		}
	}

	/// The signed bytes have a question mark for half of a character, so 2 texts would have the same signature.
	private static boolean isWholeText(String text) {
		return StandardCharsets.UTF_8.newEncoder().canEncode(text);
	}

	private static Signed signedIn(Fields fields) {
		var heartbeat = new Heartbeat(fields.name(), fields.version(),
				new WorkerPublicKeys(fields.encryptionKey(), fields.signatureKey()), fields.number());
		return new Signed(heartbeat, signedBytes(heartbeat), fields.signature());
	}

	/// Each text and key comes after its length, else the signature of 1 heartbeat could also prove another one.
	private static byte[] signedBytes(Heartbeat heartbeat) {
		byte[][] parts = { heartbeat.name().getBytes(StandardCharsets.UTF_8),
				heartbeat.version().getBytes(StandardCharsets.UTF_8), heartbeat.publicKeys().encryptionKey(),
				heartbeat.publicKeys().signatureKey() };
		int length = LABEL.length + Integer.BYTES + Long.BYTES;
		for (byte[] part : parts) {
			length += Integer.BYTES + part.length;
		}
		ByteBuffer bytes = ByteBuffer.allocate(length).put(LABEL).putInt(FORMAT);
		for (byte[] part : parts) {
			bytes.putInt(part.length).put(part);
		}
		return bytes.putLong(heartbeat.number()).array();
	}

	/// A heartbeat as it came: the signature is a proof only after a check against the signed bytes.
	public record Signed(Heartbeat heartbeat, byte[] signedBytes, byte[] signature) {

	}

	/// The names of the components are the names of the fields in the JSON text.
	private record Fields(int format, String name, String version, byte[] encryptionKey, byte[] signatureKey,
			long number, byte[] signature) {

	}

}
