package io.opencelium.core.secrets.run;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.util.Arrays;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.zip.GZIPOutputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.JobMessageForm;
import io.opencelium.common.transport.JobMessageParts;
import io.opencelium.common.transport.JobMessageStart;
import io.opencelium.common.transport.LimitedOutputStream;
import io.opencelium.execution.secrets.AesGcm;
import io.opencelium.execution.secrets.Hpke;
import io.opencelium.execution.secrets.RunKey;

/**
 * Makes the bytes that the engine gets from the data of a run: compressed, encrypted with a new key for the run, and
 * signed by core. Only the format number and the run ID stay readable. The 2 encryptions have this start as associated
 * data, so an encrypted part does not decrypt in the job message of another run.
 */
@NamedInterface(name = "job-message", propagate = false)
public final class JobMessageSeal {

	/**
	 * The most bytes of the data of 1 run as JSON, before the compression: 100 MB. Similar texts compress to very few
	 * bytes, and the engine must open the data again, in the monolith in the memory of core.
	 */
	public static final long MAX_DATA_BYTES = 100L * 1024 * 1024;

	private static final String SIGNATURE = "Ed25519";

	private final Hpke hpke = new Hpke();

	private final SecureRandom random = new SecureRandom();

	private final Supplier<PublicKey> engineKey;

	private final Supplier<PrivateKey> coreKey;

	private final long maxDataBytes;

	/**
	 * @param engineKey the X25519 public key of the engine, which encrypts the key of the run; it is read at each call
	 * @param coreKey   the Ed25519 private key of core, which signs the bytes; a new key object for each call
	 */
	JobMessageSeal(Supplier<PublicKey> engineKey, Supplier<PrivateKey> coreKey) {
		this(engineKey, coreKey, MAX_DATA_BYTES);
	}

	/** @param maxDataBytes the limit in place of {@link #MAX_DATA_BYTES}, for a test with little data */
	JobMessageSeal(Supplier<PublicKey> engineKey, Supplier<PrivateKey> coreKey, long maxDataBytes) {
		this.engineKey = engineKey;
		this.coreKey = coreKey;
		this.maxDataBytes = maxDataBytes;
	}

	/**
	 * @param secrets      the secret storage, which gives the secrets of a run at the moment of their encryption
	 * @param maxDataBytes the most bytes of the data of 1 run, before the compression
	 */
	JobMessageSeal(Supplier<PublicKey> engineKey, Supplier<PrivateKey> coreKey, SecretProvider secrets,
			long maxDataBytes) {
		this(engineKey, coreKey, maxDataBytes);
	}

	/**
	 * Each call makes a new key, so 2 calls never give the same bytes.
	 *
	 * @param run  the run ID, the same as in the data
	 * @param data makes the data of the run; it gets the encryption of the secrets with the key of this run, which it uses
	 *             only during this call
	 * @return the complete bytes for the transport
	 * @throws JobMessageTooLargeException when the data is above the limit; the seal then stops at the limit
	 * @throws SecretNotReadableException  when a secret of the run does not exist or does not decrypt
	 */
	public byte[] seal(String run, Function<RunSecrets, JobMessage> data) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Each call makes a new key, so 2 calls never give the same bytes.
	 *
	 * @param message the data of 1 run
	 * @return the complete bytes for the transport
	 * @throws JobMessageTooLargeException when the data is above the limit; the seal then stops at the limit
	 */
	public byte[] seal(JobMessage message) {
		var start = new JobMessageStart(JobMessageParts.FORMAT, message.run());
		byte[] associatedData = start.toBytes();
		byte[] iv = randomBytes(JobMessageParts.IV_LENGTH);
		byte[] runKey = randomBytes(RunKey.LENGTH);
		try {
			Hpke.Sealed encryptedKey = hpke.seal(engineKey.get(), Hpke.NO_INFO, associatedData, runKey);
			byte[] data = AesGcm.cipher(Cipher.ENCRYPT_MODE, new SecretKeySpec(runKey, "AES"), iv, associatedData)
				.doFinal(compress(message));
			return JobMessageParts.join(start, encryptedKey.encapsulatedKey(), encryptedKey.ciphertext(), iv, data,
					this::sign);
		}
		catch (GeneralSecurityException ex) {
			throw notAvailable(ex);
		}
		finally {
			Arrays.fill(runKey, (byte) 0);
		}
	}

	/** The JSON writer gives its text to the compression as a stream, so the full JSON text is never in memory. */
	private byte[] compress(JobMessage message) {
		ByteArrayOutputStream compressed = new ByteArrayOutputStream();
		try (OutputStream json = new LimitedOutputStream(new GZIPOutputStream(compressed), maxDataBytes)) {
			JobMessageForm.write(message, json);
		}
		catch (LimitedOutputStream.LimitException aboveTheLimit) {
			throw new JobMessageTooLargeException();
		}
		catch (IOException failure) {
			// No cause: the text of the exception can hold a value of a node.
			throw new IllegalStateException("The data of a job message cannot be written as JSON.");
		}
		return compressed.toByteArray();
	}

	private byte[] sign(ByteBuffer bytes) {
		try {
			Signature signature = Signature.getInstance(SIGNATURE);
			signature.initSign(coreKey.get());
			signature.update(bytes);
			return signature.sign();
		}
		catch (GeneralSecurityException ex) {
			throw notAvailable(ex);
		}
	}

	private byte[] randomBytes(int length) {
		byte[] bytes = new byte[length];
		random.nextBytes(bytes);
		return bytes;
	}

	private static IllegalStateException notAvailable(GeneralSecurityException cause) {
		return new IllegalStateException("An algorithm of the job messages is not available in this JVM.", cause);
	}

}
