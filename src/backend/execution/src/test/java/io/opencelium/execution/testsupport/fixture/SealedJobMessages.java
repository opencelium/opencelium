package io.opencelium.execution.testsupport.fixture;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.JobMessageForm;
import io.opencelium.common.transport.JobMessageStart;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.common.transport.RunSettings;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.secrets.EngineKeys;

/**
 * A core for the tests of the engine, with 2 new key pairs. It makes the bytes of a job message with its own code, so that
 * a test of the open does not depend on the seal of core. It also makes incorrect bytes with a correct signature, which
 * the seal of core never makes. The bytes of format 1 are these parts, without a length between them:
 * <ol>
 * <li>the {@link JobMessageStart}</li>
 * <li>the key of the run, 80 bytes: RFC 9180 (HPKE, base mode) with X25519, HKDF-SHA256 and AES-256-GCM. The 32-byte
 * public key of the sender comes first, and then the ciphertext with its tag. The {@code info} is empty, and the start is
 * the associated data.</li>
 * <li>the data: a random 12-byte IV, and then the JSON text, compressed with GZIP and encrypted with the key of the run
 * with AES-256-GCM, with its tag. The start is the associated data.</li>
 * <li>the signature of all bytes before it, 64 bytes, with Ed25519</li>
 * </ol>
 */
public final class SealedJobMessages {

	/** The number of bytes of a signature with Ed25519, at the end of the bytes. */
	public static final int SIGNATURE_LENGTH = 64;

	/** The number of bytes of the encrypted key of the run, after the start. */
	public static final int ENCRYPTED_KEY_LENGTH = 80;

	/** A run ID as core makes it. */
	public static final String RUN = "4f9a0c27d1b84e6fa35c70d21e98b6f3";

	/** The latest start time of {@link #aJobMessage()}. */
	public static final Instant START_BEFORE = Instant.parse("2030-01-02T03:00:00Z");

	/** A clock that stands still 1 hour before {@link #START_BEFORE}, so that the run can start. */
	public static final Clock AN_HOUR_BEFORE = Clock.fixed(START_BEFORE.minus(Duration.ofHours(1)), ZoneOffset.UTC);

	private static final SecureRandom RANDOM = new SecureRandom();

	private static final byte[] NOTHING = new byte[0];

	/** The names of the algorithms of the standard: X25519 with HKDF-SHA256, and then also HKDF-SHA256 and AES-256-GCM. */
	private static final byte[] KEM = join(ascii("KEM"), new byte[] { 0, 0x20 });

	private static final byte[] SUITE = join(ascii("HPKE"), new byte[] { 0, 0x20, 0, 1, 0, 2 });

	private final KeyPair engine = newKeyPair("X25519");

	private final KeyPair core = newKeyPair("Ed25519");

	/** The keys that open the job messages of this core. */
	public EngineKeys keys() {
		return new Keys(engine.getPrivate(), core.getPublic());
	}

	/** The data of a run with 1 node, whose URL has a credential. */
	public static JobMessage aJobMessage() {
		return new JobMessage(RUN, TenantId.of("acme"), "user", START_BEFORE,
				Map.of("request_1",
						Map.of("type", "request", "method", "GET", "url", "https://api.example.com/tickets?key=k-4711")),
				List.of(new OrderEntry.Step("request_1")), Map.of(), Map.of(), Map.of(), null,
				new RunSettings("Europe/Berlin", 86_400, false),
				new RunLimits(20, 5, 1000, 500, 5, 10_000, 5, 128, 24, 3), null);
	}

	/** A new key of a run. */
	public static byte[] newRunKey() {
		return randomBytes(32);
	}

	/** Correct bytes of format 1 with a new key of the run. */
	public byte[] seal(JobMessage message) {
		return seal(message, newRunKey());
	}

	/** Correct bytes of format 1 with the key of the run. */
	public byte[] seal(JobMessage message, byte[] runKey) {
		return seal(1, message.run(), textOf(message), runKey);
	}

	/**
	 * Bytes with a correct encryption and a correct signature.
	 *
	 * @param format the format number, which can be unknown
	 * @param json   the data, which can have an incorrect form
	 */
	public byte[] seal(int format, String run, byte[] json, byte[] runKey) {
		byte[] start = new JobMessageStart(format, run).toBytes();
		byte[] iv = randomBytes(12);
		byte[] data = encrypt(runKey, iv, start, compressed(json));
		return signed(join(start, encryptedKey(start, runKey), iv, data));
	}

	/** The bytes with a correct signature of this core in place of their last 64 bytes. */
	public byte[] signAgain(byte[] jobMessage) {
		return signed(Arrays.copyOf(jobMessage, jobMessage.length - SIGNATURE_LENGTH));
	}

	/** The JSON text of the data. */
	public static byte[] textOf(JobMessage message) {
		ByteArrayOutputStream json = new ByteArrayOutputStream();
		try {
			JobMessageForm.write(message, json);
		}
		catch (IOException refused) {
			throw new UncheckedIOException(refused);
		}
		return json.toByteArray();
	}

	private byte[] signed(byte[] bytes) {
		try {
			Signature signature = Signature.getInstance("Ed25519");
			signature.initSign(core.getPrivate());
			signature.update(bytes);
			return join(bytes, signature.sign());
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private byte[] encryptedKey(byte[] start, byte[] runKey) {
		KeyPair sender = newKeyPair("X25519");
		byte[] senderKey = bytesOf(sender.getPublic());
		byte[] sharedSecret = expand(KEM, extract(KEM, NOTHING, "eae_prk", agree(sender.getPrivate())), "shared_secret",
				join(senderKey, bytesOf(engine.getPublic())), 32);
		byte[] context = join(new byte[] { 0 }, extract(SUITE, NOTHING, "psk_id_hash", NOTHING),
				extract(SUITE, NOTHING, "info_hash", NOTHING));
		byte[] secret = extract(SUITE, sharedSecret, "secret", NOTHING);
		byte[] key = expand(SUITE, secret, "key", context, 32);
		byte[] nonce = expand(SUITE, secret, "base_nonce", context, 12);
		return join(senderKey, encrypt(key, nonce, start, runKey));
	}

	private byte[] agree(PrivateKey sender) {
		try {
			KeyAgreement agreement = KeyAgreement.getInstance("X25519");
			agreement.init(sender);
			agreement.doPhase(engine.getPublic(), true);
			return agreement.generateSecret();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** {@code LabeledExtract} of the standard. */
	private static byte[] extract(byte[] suite, byte[] salt, String label, byte[] input) {
		return hmac(salt.length == 0 ? new byte[32] : salt, join(ascii("HPKE-v1"), suite, ascii(label), input));
	}

	/** {@code LabeledExpand} of the standard, for 32 bytes or less: 1 block of HKDF. */
	private static byte[] expand(byte[] suite, byte[] key, String label, byte[] info, int length) {
		byte[] labeledInfo = join(new byte[] { 0, (byte) length }, ascii("HPKE-v1"), suite, ascii(label), info);
		return Arrays.copyOf(hmac(key, join(labeledInfo, new byte[] { 1 })), length);
	}

	private static byte[] hmac(byte[] key, byte[] bytes) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(key, "HmacSHA256"));
			return mac.doFinal(bytes);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static byte[] encrypt(byte[] key, byte[] iv, byte[] associatedData, byte[] plaintext) {
		try {
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
			cipher.updateAAD(associatedData);
			return cipher.doFinal(plaintext);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static byte[] compressed(byte[] bytes) {
		ByteArrayOutputStream compressed = new ByteArrayOutputStream();
		try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
			gzip.write(bytes);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return compressed.toByteArray();
	}

	private static KeyPair newKeyPair(String algorithm) {
		try {
			return KeyPairGenerator.getInstance(algorithm).generateKeyPair();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** The 32 bytes of an X25519 public key, which are the last ones of its X.509 form. */
	private static byte[] bytesOf(PublicKey key) {
		byte[] encoded = key.getEncoded();
		return Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length);
	}

	private static byte[] randomBytes(int length) {
		byte[] bytes = new byte[length];
		RANDOM.nextBytes(bytes);
		return bytes;
	}

	private static byte[] ascii(String text) {
		return text.getBytes(StandardCharsets.US_ASCII);
	}

	private static byte[] join(byte[]... parts) {
		ByteArrayOutputStream joined = new ByteArrayOutputStream();
		for (byte[] part : parts) {
			joined.writeBytes(part);
		}
		return joined.toByteArray();
	}

	private record Keys(PrivateKey engineKey, PublicKey coreKey) implements EngineKeys {

	}

}
