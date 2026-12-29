package io.opencelium.execution.secrets;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import io.opencelium.common.transport.CiphertextPlace;

public final class RunSecretReader {

	private final String run;

	private final RunKey key;

	public RunSecretReader(String run, RunKey key) {
		this.run = run;
		this.key = key;
	}

	/** The caller must zero the result after its use. */
	public byte[] bytesOf(CiphertextPlace place, String ciphertext) {
		try {
			return RunSecretCipher.decrypt(key.secretKey(), run, place, ciphertext);
		}
		catch (GeneralSecurityException notForThisPlace) {
			throw new IllegalStateException("A secret of the run does not decrypt.", notForThisPlace);
		}
	}

	/** Nobody can zero a text, so the caller must keep it only until the end of the request that needs it. */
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
