package io.opencelium.core.secrets.keys;

/** What a key pair of the job messages is for. Core has 1 key pair for each purpose. */
enum JobMessageKeyPurpose {

	/**
	 * The key pair of the engine of core, for X25519. Core encrypts the key of a run with the public key, and the engine
	 * decrypts it with the private key.
	 */
	ENGINE,

	/**
	 * The key pair of the signature, for Ed25519. Core signs a job message with the private key, and an engine examines
	 * the signature with the public key.
	 */
	SIGNATURE

}
