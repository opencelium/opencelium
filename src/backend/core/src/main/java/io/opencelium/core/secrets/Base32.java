package io.opencelium.core.secrets;

/**
 * The Base32 encoding of RFC 4648: the text form of a TOTP secret that an authenticator app reads.
 */
final class Base32 {

	private Base32() {
	}

	/**
	 * @param bytes the bytes to encode; the method does not change them
	 * @return the Base32 text of the bytes with the alphabet and the padding of RFC 4648
	 */
	static String encode(byte[] bytes) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
