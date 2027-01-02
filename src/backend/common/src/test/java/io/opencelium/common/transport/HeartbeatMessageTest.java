package io.opencelium.common.transport;

import java.io.IOException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The form of a heartbeat on the broker. Core and the worker can have different versions, so the names of the fields, the
/// signed bytes and the worker ID are fixed here.
class HeartbeatMessageTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/// The X.509 form of a key with the bytes 1 to 32.
	private static final String ENCRYPTION_KEY = "MCowBQYDK2VuAyEAAQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA=";

	/// The X.509 form of a key with the bytes 33 to 64.
	private static final String SIGNATURE_KEY = "MCowBQYDK2VwAyEAISIjJCUmJygpKissLS4vMDEyMzQ1Njc4OTo7PD0+P0A=";

	private static final WorkerPublicKeys KEYS = new WorkerPublicKeys(bytesOf(ENCRYPTION_KEY), bytesOf(SIGNATURE_KEY));

	private static final long NUMBER = 1_798_884_000_000L;

	private static final int LARGEST_HEARTBEAT = 8 * 1024;

	@Test
	void writeGivesTheFormatNumberEachFieldAndTheSignatureAsJson() throws IOException {
		Heartbeat heartbeat = new Heartbeat("Größe \"7\" 🚀", "1.2.0", KEYS, NUMBER, null);

		byte[] message = HeartbeatMessage.write(heartbeat, _ -> new byte[] { 1, 2, 3 });

		assertEquals(JSON.readTree("""
				{
				  "format": 1,
				  "name": "Größe \\"7\\" 🚀",
				  "version": "1.2.0",
				  "encryptionKey": "%s",
				  "signatureKey": "%s",
				  "number": 1798884000000,
				  "signature": "AQID"
				}
				""".formatted(ENCRYPTION_KEY, SIGNATURE_KEY)), JSON.readTree(message));
	}

	/// Core of another version examines the signature of these bytes. Each text and each key comes after its length in bytes:
	/// without the lengths, the signature of 1 heartbeat would also be a correct proof of another one.
	@Test
	void writeGivesTheSignerTheLabelTheFormatNumberAndEachField() {
		AtomicReference<byte[]> signed = new AtomicReference<>();

		HeartbeatMessage.write(new Heartbeat("Größe-1", "1.2.0", KEYS, NUMBER, null), bytes -> {
			signed.set(bytes.clone());
			return new byte[64];
		});

		assertEquals("6f70656e63656c69756d2d686561727462656174" // opencelium-heartbeat
				+ "00000001" // the format number
				+ "00000009" + "4772c3b6c39f652d31" // the name
				+ "00000005" + "312e322e30" // the version
				+ "0000002c" + "302a300506032b656e032100" // the encryption key
				+ "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20"
				+ "0000002c" + "302a300506032b6570032100" // the signature key
				+ "2122232425262728292a2b2c2d2e2f303132333435363738393a3b3c3d3e3f40"
				+ "000001a2d5d78100", // the number
				HexFormat.of().formatHex(signed.get()));
	}

	/// Without the core ID in the signed bytes, another sender could make a worker look like one that keeps the key of core.
	@Test
	void writeAddsTheCoreIdToTheFieldsAndToTheSignedBytesWhenTheWorkerKeepsAPublicKeyOfACore() throws IOException {
		AtomicReference<byte[]> signed = new AtomicReference<>();

		byte[] message = HeartbeatMessage.write(new Heartbeat("Größe-1", "1.2.0", KEYS, NUMBER, "c0de"), bytes -> {
			signed.set(bytes.clone());
			return new byte[] { 1, 2, 3 };
		});

		assertEquals(JSON.readTree("""
				{
				  "format": 1,
				  "name": "Größe-1",
				  "version": "1.2.0",
				  "encryptionKey": "%s",
				  "signatureKey": "%s",
				  "number": 1798884000000,
				  "coreId": "c0de",
				  "signature": "AQID"
				}
				""".formatted(ENCRYPTION_KEY, SIGNATURE_KEY)), JSON.readTree(message));
		assertEquals("6f70656e63656c69756d2d686561727462656174" // opencelium-heartbeat
				+ "00000001" // the format number
				+ "00000009" + "4772c3b6c39f652d31" // the name
				+ "00000005" + "312e322e30" // the version
				+ "0000002c" + "302a300506032b656e032100" // the encryption key
				+ "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20"
				+ "0000002c" + "302a300506032b6570032100" // the signature key
				+ "2122232425262728292a2b2c2d2e2f303132333435363738393a3b3c3d3e3f40"
				+ "00000004" + "63306465" // the core ID
				+ "000001a2d5d78100", // the number
				HexFormat.of().formatHex(signed.get()));
	}

	/// Core ignores a larger heartbeat, so a worker with a permitted name would never show in the list.
	@Test
	void writeGives8KbOrLessWhenTheNameHas255CharactersThatNeedTheMostBytes() {
		Heartbeat heartbeat = new Heartbeat("🚀".repeat(255), "10.20.30-SNAPSHOT", KEYS, Long.MAX_VALUE, null);

		byte[] message = HeartbeatMessage.write(heartbeat, _ -> new byte[64]);

		assertTrue(message.length <= LARGEST_HEARTBEAT, () -> message.length + " bytes");
	}

	/// The expected ID comes from the program `shasum`, for the bytes of the encryption key and then those of the signature
	/// key. With another ID after an update, each worker of an installation would be a new worker.
	@Test
	void workerIdGivesTheSha256HashOfThe2PublicKeys() {
		assertEquals("09856f4fefdb203eaf6ea80636c75eb14ce3740a40fc66ac3678a139a7e7704d", KEYS.workerId());
	}

	private static byte[] bytesOf(String base64) {
		return Base64.getDecoder().decode(base64);
	}

}
