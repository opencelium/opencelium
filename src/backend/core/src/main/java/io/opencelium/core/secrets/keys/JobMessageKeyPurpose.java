package io.opencelium.core.secrets.keys;

/**
 * The database keeps the name, and the encryption of the private key authenticates it: a renamed purpose makes the
 * stored key pairs unreadable.
 */
enum JobMessageKeyPurpose {

	ENGINE("X25519"),

	SIGNATURE("Ed25519");

	private final String algorithm;

	JobMessageKeyPurpose(String algorithm) {
		this.algorithm = algorithm;
	}

	String algorithm() {
		return algorithm;
	}

}
