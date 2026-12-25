package io.opencelium.execution.secrets;

/** The encryption algorithm that {@link Hpke} uses with the key that it derives. */
enum HpkeAead {

	/** Only for the test vectors of RFC 9180: the standard has none for the other algorithm with X25519. */
	AES_128_GCM((byte) 1, 16),

	/** The algorithm of each job message. */
	AES_256_GCM((byte) 2, 32);

	private final byte id;

	private final int keyLength;

	HpkeAead(byte id, int keyLength) {
		this.id = id;
		this.keyLength = keyLength;
	}

	/** @return the number of the algorithm in the standard */
	byte id() {
		return id;
	}

	/** @return the length of the key in bytes */
	int keyLength() {
		return keyLength;
	}

}
