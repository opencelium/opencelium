package io.opencelium.execution.secrets;

enum HpkeAead {

	/** Only for the test vectors of RFC 9180, which has none for AES-256-GCM with X25519. */
	AES_128_GCM((byte) 1, 16),

	AES_256_GCM((byte) 2, 32);

	private final byte id;

	private final int keyLength;

	HpkeAead(byte id, int keyLength) {
		this.id = id;
		this.keyLength = keyLength;
	}

	byte id() {
		return id;
	}

	int keyLength() {
		return keyLength;
	}

}
