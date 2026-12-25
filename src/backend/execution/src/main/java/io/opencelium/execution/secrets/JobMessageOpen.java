package io.opencelium.execution.secrets;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.NoSuchAlgorithmException;
import java.security.Signature;
import java.util.Optional;
import java.util.zip.GZIPInputStream;

import javax.crypto.Cipher;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.JobMessageForm;
import io.opencelium.common.transport.JobMessageParts;

/**
 * Opens the bytes of a job message with the keys of the engine. It examines the signature of core before it decrypts, so
 * bytes that core did not sign cost no decryption.
 */
public final class JobMessageOpen {

	private static final String SIGNATURE = "Ed25519";

	private final Hpke hpke = new Hpke();

	private final EngineKeys keys;

	/** @param keys the keys of the engine; each open asks for them again */
	public JobMessageOpen(EngineKeys keys) {
		this.keys = keys;
	}

	/**
	 * @param jobMessage the bytes as the transport gave them, which can be changed or damaged
	 * @return the opened job message, whose key the caller closes; nothing when the format number is unknown, when the
	 *         signature is not the one of core, and when the bytes do not decrypt or do not have the form of a job message
	 * @throws IllegalStateException when the JDK does not have an algorithm, because then the job message is not the cause
	 */
	public Optional<OpenedJobMessage> open(byte[] jobMessage) {
		Optional<JobMessageParts> parts = JobMessageParts.split(jobMessage);
		try {
			return parts.isPresent() && isSignedByCore(parts.get()) ? decrypt(parts.get()) : Optional.empty();
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("An algorithm of the job messages is not available in this JVM.", ex);
		}
		catch (GeneralSecurityException | IOException refused) {
			return Optional.empty();
		}
	}

	private boolean isSignedByCore(JobMessageParts parts) throws GeneralSecurityException {
		Signature signature = Signature.getInstance(SIGNATURE);
		signature.initVerify(keys.coreKey());
		signature.update(parts.signedBytes());
		return signature.verify(parts.signature());
	}

	/** Only an opened job message gives the key to the caller. Without one, the use of the key ends here. */
	private Optional<OpenedJobMessage> decrypt(JobMessageParts parts) throws GeneralSecurityException, IOException {
		RunKey key = keyOf(parts);
		Optional<JobMessage> data = Optional.empty();
		try {
			data = dataOf(parts, key);
		}
		finally {
			if (data.isEmpty()) {
				key.close();
			}
		}
		return data.map(message -> new OpenedJobMessage(message, key));
	}

	private RunKey keyOf(JobMessageParts parts) throws GeneralSecurityException {
		return new RunKey(hpke.open(keys.engineKey(), parts.senderKey(), Hpke.NO_INFO, parts.start().toBytes(),
				parts.encryptedKey()));
	}

	/** The JSON reader gets the compressed data as a stream, so the full JSON text is never in memory. */
	private static Optional<JobMessage> dataOf(JobMessageParts parts, RunKey key)
			throws GeneralSecurityException, IOException {
		byte[] compressed = AesGcm
			.cipher(Cipher.DECRYPT_MODE, key.secretKey(), parts.iv(), parts.start().toBytes())
			.doFinal(parts.data());
		try (InputStream json = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
			return JobMessageForm.read(json);
		}
	}

}
