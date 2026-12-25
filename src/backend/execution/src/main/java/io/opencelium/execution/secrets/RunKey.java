package io.opencelium.execution.secrets;

import javax.crypto.SecretKey;

/** The key of 1 run, in memory only. Core makes a new one for each run, and it encrypts the data of the run. */
public final class RunKey {

	/** @return the key for AES with 256 bits: a new key object for 1 operation */
	public SecretKey secretKey() {
		throw new UnsupportedOperationException();
	}

}
