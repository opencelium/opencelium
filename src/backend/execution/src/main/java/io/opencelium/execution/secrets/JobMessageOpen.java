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

public final class JobMessageOpen {

	/// The algorithm of the key pair with which core signs.
	static final String SIGNATURE = "Ed25519";

	private final Hpke hpke = new Hpke();

	private final EngineKeys keys;

	public JobMessageOpen(EngineKeys keys) {
		this.keys = keys;
	}

	public Optional<OpenedJobMessage> open(byte[] jobMessage) {
		Optional<JobMessageParts> parts = JobMessageParts.split(jobMessage);
		try {
			// The signature first, so that bytes that core did not sign cost no decryption.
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

	private static Optional<JobMessage> dataOf(JobMessageParts parts, RunKey key)
			throws GeneralSecurityException, IOException {
		byte[] compressed = AesGcm
			.cipher(Cipher.DECRYPT_MODE, key.secretKey(), parts.iv(), parts.start().toBytes())
			.doFinal(parts.data());
		// As a stream, so that the full JSON text is never in the memory.
		try (InputStream json = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
			return JobMessageForm.read(json);
		}
	}

}
