package io.opencelium.execution.secrets;

import java.security.GeneralSecurityException;
import java.security.PrivateKey;

/**
 * The encryption for the owner of a private key, as RFC 9180 (HPKE) describes it for its base mode: X25519, then
 * HKDF-SHA256, then AES-GCM. The JDK has the 3 algorithms, and this class joins them.
 */
final class Hpke {

	private final HpkeAead aead;

	Hpke(HpkeAead aead) {
		this.aead = aead;
	}

	/**
	 * Decrypts the first ciphertext of a sender.
	 *
	 * @param receiver        the X25519 private key of the receiver; its public key comes from it
	 * @param encapsulatedKey the 32 bytes of the public key that the sender made for this ciphertext
	 * @param info            the {@code info} of the standard, which the sender used too
	 * @param associatedData  the data that the ciphertext proves and does not hold
	 * @param ciphertext      the encrypted bytes with their 16-byte tag at the end
	 * @return the plaintext
	 * @throws GeneralSecurityException when 1 of the values is not the one of the sender
	 */
	byte[] open(PrivateKey receiver, byte[] encapsulatedKey, byte[] info, byte[] associatedData, byte[] ciphertext)
			throws GeneralSecurityException {
		throw new UnsupportedOperationException();
	}

}
