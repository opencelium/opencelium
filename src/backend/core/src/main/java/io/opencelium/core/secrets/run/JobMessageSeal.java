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

@NamedInterface(name = "job-message", propagate = false)
public final class JobMessageSeal {

	/**
	 * Before the compression: similar texts compress to very few bytes, and the engine must open the data again, in the
	 * monolith in the memory of core.
	 */
	public static final long MAX_DATA_BYTES = 100L * 1024 * 1024;

	private static final String SIGNATURE = "Ed25519";

	private final Hpke hpke = new Hpke();

	private final SecureRandom random = new SecureRandom();

	private final Supplier<PublicKey> engineKey;

	private final Supplier<PrivateKey> coreKey;

	private final SecretProvider secrets;

	private final long maxDataBytes;

	JobMessageSeal(Supplier<PublicKey> engineKey, Supplier<PrivateKey> coreKey, SecretProvider secrets,
			long maxDataBytes) {
		this.engineKey = engineKey;
		this.coreKey = coreKey;
		this.secrets = secrets;
		this.maxDataBytes = maxDataBytes;
	}

	public byte[] seal(String run, Function<RunSecrets, JobMessage> data) {
		var start = new JobMessageStart(JobMessageParts.FORMAT, run);
		// With the run ID: an encrypted part must not decrypt in the job message of another run.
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
