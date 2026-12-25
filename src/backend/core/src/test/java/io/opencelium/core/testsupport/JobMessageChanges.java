package io.opencelium.core.testsupport;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Changes of the bytes of a job message, as a person with access to the transport can make them. Each method gives new
 * bytes. The bytes start with the format number 1 and the run ID in readable form, and their last 64 bytes are the
 * signature of all bytes before it, with Ed25519.
 */
public final class JobMessageChanges {

	private static final int SIGNATURE_LENGTH = 64;

	private JobMessageChanges() {
	}

	/** Another value of the byte at the index. */
	public static byte[] changeByte(byte[] jobMessage, int index) {
		byte[] changed = jobMessage.clone();
		changed[index] ^= 1;
		return changed;
	}

	/** Another value of the byte in the middle, which belongs to an encrypted part. */
	public static byte[] changeTheEncryptedPart(byte[] jobMessage) {
		return changeByte(jobMessage, jobMessage.length / 2);
	}

	/** Another value of the last byte. */
	public static byte[] changeTheSignature(byte[] jobMessage) {
		return changeByte(jobMessage, jobMessage.length - 1);
	}

	/** The format number 2 in place of 1. */
	public static byte[] changeTheFormatNumber(byte[] jobMessage) {
		assertThat(jobMessage[0]).as("the first byte of the job message").isEqualTo((byte) '1');
		byte[] changed = jobMessage.clone();
		changed[0] = '2';
		return changed;
	}

	/** The run ID of another run in the readable start. The 2 run IDs have the same number of characters. */
	public static byte[] nameAnotherRun(byte[] jobMessage, String anotherRun) {
		String text = new String(jobMessage, StandardCharsets.ISO_8859_1);
		String run = text.substring(1).replaceFirst("(?s)^\\W+(\\w{" + anotherRun.length() + "}).*", "$1");
		assertThat(run).as("the run ID in the job message").matches("[a-z0-9]+").isNotEqualTo(anotherRun);
		return text.replace(run, anotherRun).getBytes(StandardCharsets.ISO_8859_1);
	}

	/** The job message without its last byte. */
	public static byte[] cut(byte[] jobMessage) {
		return Arrays.copyOf(jobMessage, jobMessage.length - 1);
	}

	/** A correct signature of the same bytes, with a new key that is not the one of core. */
	public static byte[] signWithAnotherKey(byte[] jobMessage) {
		int signed = jobMessage.length - SIGNATURE_LENGTH;
		try {
			PrivateKey another = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().getPrivate();
			Signature signature = Signature.getInstance("Ed25519");
			signature.initSign(another);
			signature.update(jobMessage, 0, signed);
			byte[] changed = Arrays.copyOf(jobMessage, jobMessage.length);
			System.arraycopy(signature.sign(), 0, changed, signed, SIGNATURE_LENGTH);
			return changed;
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
