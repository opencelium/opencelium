package io.opencelium.execution.secrets;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import io.opencelium.common.transport.CiphertextPlace;

/**
 * Decrypts the secrets in the data of 1 run, each one directly before its use. The object keeps no plaintext, and it gives
 * no secret after the close of the key of the run.
 */
public final class RunSecretReader {

	private final String run;

	private final RunKey key;

	/**
	 * @param run the run ID
	 * @param key the key of the run, which the caller closes at the end of the run
	 */
	public RunSecretReader(String run, RunKey key) {
		this.run = run;
		this.key = key;
	}

	/**
	 * @param place      the place of the secret in the data of the run
	 * @param ciphertext the ciphertext at this place
	 * @return the secret, a new array that the caller zeroes after use
	 * @throws IllegalStateException when the key of the run is closed, and when the text is no ciphertext for this place.
	 *                               The exception shows no part of the text.
	 */
	public byte[] bytesOf(CiphertextPlace place, String ciphertext) {
		try {
			return RunSecretCipher.decrypt(key.secretKey(), run, place, ciphertext);
		}
		catch (GeneralSecurityException notForThisPlace) {
			throw new IllegalStateException("A secret of the run does not decrypt.", notForThisPlace);
		}
	}

	/**
	 * Gives a secret for a caller that must put it into another text. Nobody can zero a text, so the caller keeps it only
	 * until the end of the request that needs it.
	 *
	 * @param place      the place of the secret in the data of the run
	 * @param ciphertext the ciphertext at this place
	 * @return the secret as a text
	 * @throws IllegalStateException as {@link #bytesOf} describes it
	 */
	public String textOf(CiphertextPlace place, String ciphertext) {
		byte[] secret = bytesOf(place, ciphertext);
		try {
			return new String(secret, StandardCharsets.UTF_8);
		}
		finally {
			Arrays.fill(secret, (byte) 0);
		}
	}

}
