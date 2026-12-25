package io.opencelium.execution.secrets;

/** The encryption algorithm that {@link Hpke} uses with the key that it derives. */
enum HpkeAead {

	/** Only for the test vectors of RFC 9180: the standard has none for the other algorithm with X25519. */
	AES_128_GCM,

	/** The algorithm of each job message. */
	AES_256_GCM

}
