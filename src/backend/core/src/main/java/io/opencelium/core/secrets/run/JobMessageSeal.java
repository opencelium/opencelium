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
import java.util.function.Supplier;
import java.util.zip.GZIPOutputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.JobMessageForm;
import io.opencelium.common.transport.JobMessageParts;
import io.opencelium.common.transport.JobMessageStart;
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

	private static final String SIGNATURE = "Ed25519";

	private final Hpke hpke = new Hpke();

	private final SecureRandom random = new SecureRandom();

	private final Supplier<PublicKey> engineKey;

	private final Supplier<PrivateKey> coreKey;

	/**
	 * @param engineKey the X25519 public key of the engine, which encrypts the key of the run; it is read at each call
	 * @param coreKey   the Ed25519 private key of core, which signs the bytes; a new key object for each call
	 */
	JobMessageSeal(Supplier<PublicKey> engineKey, Supplier<PrivateKey> coreKey) {
		this.engineKey = engineKey;
		this.coreKey = coreKey;
	}

	/**
	 * Each call makes a new key, so 2 calls never give the same bytes.
	 *
	 * @param message the data of 1 run
	 * @return the complete bytes for the transport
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
	private static byte[] compress(JobMessage message) {
		ByteArrayOutputStream compressed = new ByteArrayOutputStream();
		try (OutputStream json = new GZIPOutputStream(compressed)) {
			JobMessageForm.write(message, json);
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
