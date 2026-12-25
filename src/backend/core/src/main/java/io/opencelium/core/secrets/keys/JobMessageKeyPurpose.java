package io.opencelium.core.secrets.keys;

/**
 * What a key pair of the job messages is for. Core has 1 key pair for each purpose. The database keeps the name of the
 * purpose, and the encryption of the private key authenticates it, so a renamed purpose makes the stored key pairs
 * unreadable.
 */
enum JobMessageKeyPurpose {

	/**
	 * The key pair of the engine of core, for X25519. Core encrypts the key of a run with the public key, and the
	 * engine decrypts it with the private key.
	 */
	ENGINE("X25519"),

	/**
	 * The key pair of the signature, for Ed25519. Core signs a job message with the private key, and an engine examines
	 * the signature with the public key.
	 */
	SIGNATURE("Ed25519");

	private final String algorithm;

	JobMessageKeyPurpose(String algorithm) {
		this.algorithm = algorithm;
	}

	/** The name that the JDK gives to the algorithm and to its curve. */
	String algorithm() {
		return algorithm;
	}

}
