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
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.zip.GZIPOutputStream;

import javax.crypto.Cipher;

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
 * data, so an encrypted part does not decrypt in the job message of another run. The data has each secret of the run only
 * as a ciphertext, so the engine has no plaintext of a secret after it opened the data.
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

	private final SecretProvider secrets;

	private final long maxDataBytes;

	/**
	 * @param engineKey    the X25519 public key of the engine, which encrypts the key of the run; it is read at each call
	 * @param coreKey      the Ed25519 private key of core, which signs the bytes; a new key object for each call
	 * @param secrets      the secret storage, which gives the secrets of a run at the moment of their encryption
	 * @param maxDataBytes the most bytes of the data of 1 run, before the compression
	 */
	JobMessageSeal(Supplier<PublicKey> engineKey, Supplier<PrivateKey> coreKey, SecretProvider secrets,
			long maxDataBytes) {
		this.engineKey = engineKey;
		this.coreKey = coreKey;
		this.secrets = secrets;
		this.maxDataBytes = maxDataBytes;
	}

	/**
	 * Each call makes a new key, so 2 calls never give the same bytes. The key is zeroed at the end of the call, also after
	 * an exception.
	 *
	 * @param run  the run ID, the same as in the data
	 * @param data makes the data of the run; it gets the encryption of the secrets with the key of this run, which it uses
	 *             only during this call
	 * @return the complete bytes for the transport
	 * @throws JobMessageTooLargeException when the data is above the limit; the seal then stops at the limit
	 * @throws SecretNotReadableException  when a secret of the run does not exist or does not decrypt
	 * @throws IllegalArgumentException    when the data has another run ID
	 */
	public byte[] seal(String run, Function<RunSecrets, JobMessage> data) {
		var start = new JobMessageStart(JobMessageParts.FORMAT, run);
		byte[] associatedData = start.toBytes();
		byte[] iv = randomBytes(JobMessageParts.IV_LENGTH);
		byte[] keyBytes = randomBytes(RunKey.LENGTH);
		try (RunKey key = new RunKey(keyBytes)) {
			byte[] compressed = compress(messageOf(run, data, key));
			Hpke.Sealed encryptedKey = hpke.seal(engineKey.get(), Hpke.NO_INFO, associatedData, keyBytes);
			byte[] encryptedData = AesGcm.cipher(Cipher.ENCRYPT_MODE, key.secretKey(), iv, associatedData)
				.doFinal(compressed);
			return JobMessageParts.join(start, encryptedKey.encapsulatedKey(), encryptedKey.ciphertext(), iv,
					encryptedData, this::sign);
		}
		catch (GeneralSecurityException ex) {
			throw notAvailable(ex);
		}
	}

	/** The associated data of each secret has the run ID, so a secret does not decrypt in the data of another run. */
	private JobMessage messageOf(String run, Function<RunSecrets, JobMessage> data, RunKey key) {
		JobMessage message = data.apply(new RunSecrets(run, key, secrets, maxDataBytes));
		if (!message.run().equals(run)) {
			throw new IllegalArgumentException("The data of a job message has the run ID of another run.");
		}
		return message;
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
