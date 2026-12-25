package io.opencelium.execution.secrets;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;

import javax.crypto.Cipher;
import javax.crypto.KDF;
import javax.crypto.KEM;
import javax.crypto.SecretKey;
import javax.crypto.spec.HKDFParameterSpec;

/**
 * The encryption for the owner of a private key, as RFC 9180 (HPKE) describes it for its base mode: X25519, then
 * HKDF-SHA256, then AES-GCM. The JDK has the 3 algorithms, and this class joins them: the key encapsulation of the JDK
 * gives the sender and the receiver the same shared secret, and the key schedule of the standard makes the key and the
 * nonce from it. Core encrypts the key of a run with it, and the engine decrypts that key.
 * <p>
 * Each call of the seal makes a new key pair for the sender, so a derived key encrypts only 1 text. Thus the class has no
 * number of a text: each text is the first one, whose nonce is the derived nonce itself.
 */
public final class Hpke {

	/** The {@code info} of a caller that has nothing to say about its use. */
	public static final byte[] NO_INFO = {};

	/** The key encapsulation of the standard, which selects X25519 and HKDF-SHA256 from the type of the key. */
	private static final String KEY_ENCAPSULATION = "DHKEM";

	private static final String KEY_DERIVATION = "HKDF-SHA256";

	private static final byte[] VERSION = ascii("HPKE-v1");

	private static final byte BASE_MODE = 0;

	private static final int NONCE_LENGTH = 12;

	private static final byte[] NOTHING = {};

	private final HpkeAead aead;

	/** The numbers of the algorithms, which take part in each derivation. */
	private final byte[] suite;

	/** With AES-256-GCM, the algorithm of the job messages. */
	public Hpke() {
		this(HpkeAead.AES_256_GCM);
	}

	Hpke(HpkeAead aead) {
		this.aead = aead;
		// X25519 with HKDF-SHA256 has the number 0x0020, and HKDF-SHA256 alone has the number 0x0001.
		this.suite = join(ascii("HPKE"), new byte[] { 0, 0x20, 0, 1, 0, aead.id() });
	}

	/**
	 * Encrypts 1 text for the owner of the private key.
	 *
	 * @param receiver       the X25519 public key of the receiver
	 * @param info           the {@code info} of the standard, for example {@link #NO_INFO}
	 * @param associatedData the data that the ciphertext proves and does not hold
	 * @param plaintext      the text; the caller zeroes it
	 * @return the ciphertext, with the public key that the receiver needs for it
	 * @throws GeneralSecurityException when the key is no key for X25519, or the JDK does not have an algorithm
	 */
	public Sealed seal(PublicKey receiver, byte[] info, byte[] associatedData, byte[] plaintext)
			throws GeneralSecurityException {
		KEM.Encapsulated shared = KEM.getInstance(KEY_ENCAPSULATION).newEncapsulator(receiver).encapsulate();
		byte[] ciphertext = cipher(Cipher.ENCRYPT_MODE, shared.key(), info, associatedData).doFinal(plaintext);
		return new Sealed(shared.encapsulation(), ciphertext);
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
		SecretKey shared = KEM.getInstance(KEY_ENCAPSULATION).newDecapsulator(receiver).decapsulate(encapsulatedKey);
		return cipher(Cipher.DECRYPT_MODE, shared, info, associatedData).doFinal(ciphertext);
	}

	/** The key schedule of the standard for the base mode, which has no key that the 2 sides knew before. */
	private Cipher cipher(int mode, SecretKey shared, byte[] info, byte[] associatedData)
			throws GeneralSecurityException {
		KDF hkdf = KDF.getInstance(KEY_DERIVATION);
		byte[] context = join(new byte[] { BASE_MODE },
				hkdf.deriveData(extraction("psk_id_hash", NOTHING).extractOnly()),
				hkdf.deriveData(extraction("info_hash", info).extractOnly()));
		SecretKey secret = hkdf.deriveKey("Generic", extraction("secret", NOTHING).addSalt(shared).extractOnly());
		SecretKey key = hkdf.deriveKey("AES", expansion(secret, "key", context, aead.keyLength()));
		byte[] nonce = hkdf.deriveData(expansion(secret, "base_nonce", context, NONCE_LENGTH));
		return AesGcm.cipher(mode, key, nonce, associatedData);
	}

	/** {@code LabeledExtract} of the standard, without a salt. */
	private HKDFParameterSpec.Builder extraction(String label, byte[] input) {
		return HKDFParameterSpec.ofExtract().addIKM(join(VERSION, suite, ascii(label), input));
	}

	/** {@code LabeledExpand} of the standard, which puts the length in 2 bytes before the label. */
	private HKDFParameterSpec expansion(SecretKey key, String label, byte[] context, int length) {
		return HKDFParameterSpec.expandOnly(key,
				join(new byte[] { 0, (byte) length }, VERSION, suite, ascii(label), context), length);
	}

	private static byte[] ascii(String text) {
		return text.getBytes(StandardCharsets.US_ASCII);
	}

	private static byte[] join(byte[]... parts) {
		ByteArrayOutputStream joined = new ByteArrayOutputStream();
		for (byte[] part : parts) {
			joined.writeBytes(part);
		}
		return joined.toByteArray();
	}

	/**
	 * 1 encrypted text for the owner of a private key.
	 *
	 * @param encapsulatedKey the 32 bytes of the public key that the sender made for this text
	 * @param ciphertext      the encrypted bytes with their 16-byte tag at the end
	 */
	public record Sealed(byte[] encapsulatedKey, byte[] ciphertext) {

	}

}
