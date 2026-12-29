package io.opencelium.core.secrets.run;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.springframework.data.mapping.MappingException;
import org.springframework.modulith.NamedInterface;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.transport.CiphertextPlace;
import io.opencelium.core.secrets.SecretDecryptionException;
import io.opencelium.core.secrets.keys.WrongKeyException;
import io.opencelium.execution.secrets.RunKey;
import io.opencelium.execution.secrets.RunSecretCipher;

@NamedInterface(name = "job-message", propagate = false)
public final class RunSecrets {

	private final String run;

	private final RunKey key;

	private final SecretProvider storage;

	private long freeCharacters;

	RunSecrets(String run, RunKey key, SecretProvider storage, long maxCharacters) {
		this.run = run;
		this.key = key;
		this.storage = storage;
		this.freeCharacters = maxCharacters;
	}

	public String encrypt(SecretReference secret, CiphertextPlace place) {
		return encryptAndZero(read(secret), place);
	}

	/** Encrypts a secret that core keeps as a text, because its item was public when the connector got the text. */
	public String encrypt(String text, CiphertextPlace place) {
		return encryptAndZero(text.getBytes(StandardCharsets.UTF_8), place);
	}

	/**
	 * Not for each exception: a database that does not answer keeps its own exception, because the next run can be
	 * successful.
	 */
	private byte[] read(SecretReference secret) {
		try {
			return storage.read(secret);
		}
		catch (IllegalStateException | SecretDecryptionException | MappingException | WrongKeyException notReadable) {
			throw new SecretNotReadableException(notReadable.getClass());
		}
	}

	private String encryptAndZero(byte[] plaintext, CiphertextPlace place) {
		try {
			String ciphertext = RunSecretCipher.encrypt(key.secretKey(), run, place, plaintext);
			freeCharacters -= ciphertext.length();
			if (freeCharacters < 0) {
				throw new JobMessageTooLargeException();
			}
			return ciphertext;
		}
		finally {
			Arrays.fill(plaintext, (byte) 0);
		}
	}

}
