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

/**
 * Encrypts the secrets of 1 run with the key of that run, while {@link JobMessageSeal} makes its job message. A caller
 * gives a secret reference and gets a ciphertext, so no plaintext of the secret storage leaves this feature. After the
 * seal, the key of the run is closed, and the object encrypts nothing any more.
 */
@NamedInterface(name = "job-message", propagate = false)
public final class RunSecrets {

	private final String run;

	private final RunKey key;

	private final SecretProvider storage;

	private long freeCharacters;

	/** @param maxCharacters the most characters that all ciphertexts of the run have together */
	RunSecrets(String run, RunKey key, SecretProvider storage, long maxCharacters) {
		this.run = run;
		this.key = key;
		this.storage = storage;
		this.freeCharacters = maxCharacters;
	}

	/**
	 * Reads the secret from the secret storage and encrypts it.
	 *
	 * @param place the place of the ciphertext in the data of the run
	 * @return the ciphertext for the engine
	 * @throws SecretNotReadableException when the secret does not exist or does not decrypt
	 * @throws JobMessageTooLargeException when the ciphertexts of the run are above the limit of its data
	 */
	public String encrypt(SecretReference secret, CiphertextPlace place) {
		return encryptAndZero(read(secret), place);
	}

	/**
	 * Encrypts a secret that core keeps as a text, because its item was public when the connector got the text.
	 *
	 * @param place the place of the ciphertext in the data of the run
	 * @return the ciphertext for the engine
	 * @throws JobMessageTooLargeException when the ciphertexts of the run are above the limit of its data
	 */
	public String encrypt(String text, CiphertextPlace place) {
		return encryptAndZero(text.getBytes(StandardCharsets.UTF_8), place);
	}

	/**
	 * Only the exceptions of a missing or damaged secret and of its data key are a reason of the run. A database that does
	 * not answer keeps its own exception, because the next start can be successful.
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
