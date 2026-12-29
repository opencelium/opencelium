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
 * The base mode of RFC 9180, which Java 25 does not have. The standard gives each label, number and order here: after a
 * change, an engine of another version cannot open a job message.
 */
public final class Hpke {

	public static final byte[] NO_INFO = {};

	// The JDK selects X25519 and HKDF-SHA256 from the type of the key.
	private static final String KEY_ENCAPSULATION = "DHKEM";

	private static final String KEY_DERIVATION = "HKDF-SHA256";

	private static final byte[] VERSION = ascii("HPKE-v1");

	private static final byte BASE_MODE = 0;

	private static final int NONCE_LENGTH = 12;

	private static final byte[] NOTHING = {};

	private final HpkeAead aead;

	private final byte[] suite;

	public Hpke() {
		this(HpkeAead.AES_256_GCM);
	}

	Hpke(HpkeAead aead) {
		this.aead = aead;
		// X25519 with HKDF-SHA256 has the number 0x0020, and HKDF-SHA256 alone has the number 0x0001.
		this.suite = join(ascii("HPKE"), new byte[] { 0, 0x20, 0, 1, 0, aead.id() });
	}

	public Sealed seal(PublicKey receiver, byte[] info, byte[] associatedData, byte[] plaintext)
			throws GeneralSecurityException {
		KEM.Encapsulated shared = KEM.getInstance(KEY_ENCAPSULATION).newEncapsulator(receiver).encapsulate();
		byte[] ciphertext = cipher(Cipher.ENCRYPT_MODE, shared.key(), info, associatedData).doFinal(plaintext);
		return new Sealed(shared.encapsulation(), ciphertext);
	}

	byte[] open(PrivateKey receiver, byte[] encapsulatedKey, byte[] info, byte[] associatedData, byte[] ciphertext)
			throws GeneralSecurityException {
		SecretKey shared = KEM.getInstance(KEY_ENCAPSULATION).newDecapsulator(receiver).decapsulate(encapsulatedKey);
		return cipher(Cipher.DECRYPT_MODE, shared, info, associatedData).doFinal(ciphertext);
	}

	private Cipher cipher(int mode, SecretKey shared, byte[] info, byte[] associatedData)
			throws GeneralSecurityException {
		KDF hkdf = KDF.getInstance(KEY_DERIVATION);
		byte[] context = join(new byte[] { BASE_MODE },
				hkdf.deriveData(extraction("psk_id_hash", NOTHING).extractOnly()),
				hkdf.deriveData(extraction("info_hash", info).extractOnly()));
		SecretKey secret = hkdf.deriveKey("Generic", extraction("secret", NOTHING).addSalt(shared).extractOnly());
		SecretKey key = hkdf.deriveKey("AES", expansion(secret, "key", context, aead.keyLength()));
		// Without the number of the text: each seal makes a new key pair, so a derived key encrypts only 1 text.
		byte[] nonce = hkdf.deriveData(expansion(secret, "base_nonce", context, NONCE_LENGTH));
		return AesGcm.cipher(mode, key, nonce, associatedData);
	}

	private HKDFParameterSpec.Builder extraction(String label, byte[] input) {
		return HKDFParameterSpec.ofExtract().addIKM(join(VERSION, suite, ascii(label), input));
	}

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

	public record Sealed(byte[] encapsulatedKey, byte[] ciphertext) {

	}

}
