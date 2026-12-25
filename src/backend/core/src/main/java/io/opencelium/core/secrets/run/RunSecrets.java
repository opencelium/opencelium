package io.opencelium.core.secrets.run;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.transport.CiphertextPlace;

/**
 * Encrypts the secrets of 1 run with the key of that run, while {@link JobMessageSeal} makes its job message. A caller
 * gives a secret reference and gets a ciphertext, so no plaintext of the secret storage leaves this feature.
 */
@NamedInterface(name = "job-message", propagate = false)
public final class RunSecrets {

	RunSecrets() {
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
		throw new UnsupportedOperationException();
	}

	/**
	 * Encrypts a secret that core keeps as a text, because its item was public when the connector got the text.
	 *
	 * @param place the place of the ciphertext in the data of the run
	 * @return the ciphertext for the engine
	 * @throws JobMessageTooLargeException when the ciphertexts of the run are above the limit of its data
	 */
	public String encrypt(String text, CiphertextPlace place) {
		throw new UnsupportedOperationException();
	}

}
