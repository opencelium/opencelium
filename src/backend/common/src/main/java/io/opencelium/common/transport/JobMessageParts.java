package io.opencelium.common.transport;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Optional;
import java.util.function.Function;

public final class JobMessageParts {

	/** A change of the parts or of their lengths needs a new number too, when a released engine knows the old one. */
	public static final int FORMAT = 1;

	public static final int IV_LENGTH = 12;

	private static final int SENDER_KEY_LENGTH = 32;

	private static final int ENCRYPTED_KEY_LENGTH = 48;

	private static final int SIGNATURE_LENGTH = 64;

	private final JobMessageStart start;

	private final byte[] jobMessage;

	private final int startLength;

	private JobMessageParts(JobMessageStart start, byte[] jobMessage) {
		this.start = start;
		this.jobMessage = jobMessage;
		this.startLength = start.toBytes().length;
	}

	public static byte[] join(JobMessageStart start, byte[] senderKey, byte[] encryptedKey, byte[] iv, byte[] data,
			Function<ByteBuffer, byte[]> signer) {
		if (start.format() != FORMAT) {
			throw new IllegalArgumentException("The parts have the format number " + FORMAT + ", not " + start.format()
					+ ".");
		}
		byte[] startBytes = start.toBytes();
		ByteBuffer joined = ByteBuffer
			.allocate(startBytes.length + SENDER_KEY_LENGTH + ENCRYPTED_KEY_LENGTH + IV_LENGTH + data.length
					+ SIGNATURE_LENGTH)
			.put(startBytes)
			.put(requireLength(senderKey, SENDER_KEY_LENGTH))
			.put(requireLength(encryptedKey, ENCRYPTED_KEY_LENGTH))
			.put(requireLength(iv, IV_LENGTH))
			.put(data);
		byte[] signature = signer.apply(joined.asReadOnlyBuffer().flip());
		return joined.put(requireLength(signature, SIGNATURE_LENGTH)).array();
	}

	/** Proves nothing: the caller must examine the signature before it uses another part. */
	public static Optional<JobMessageParts> split(byte[] jobMessage) {
		return JobMessageStart.readFrom(jobMessage)
			.filter(start -> start.format() == FORMAT)
			.map(start -> new JobMessageParts(start, jobMessage))
			.filter(parts -> parts.signatureStart() >= parts.dataStart());
	}

	public JobMessageStart start() {
		return start;
	}

	public byte[] senderKey() {
		return bytes(startLength, SENDER_KEY_LENGTH);
	}

	public byte[] encryptedKey() {
		return bytes(startLength + SENDER_KEY_LENGTH, ENCRYPTED_KEY_LENGTH);
	}

	public byte[] iv() {
		return bytes(dataStart() - IV_LENGTH, IV_LENGTH);
	}

	public byte[] data() {
		return bytes(dataStart(), signatureStart() - dataStart());
	}

	public ByteBuffer signedBytes() {
		return ByteBuffer.wrap(jobMessage, 0, signatureStart()).asReadOnlyBuffer();
	}

	public byte[] signature() {
		return bytes(signatureStart(), SIGNATURE_LENGTH);
	}

	private int dataStart() {
		return startLength + SENDER_KEY_LENGTH + ENCRYPTED_KEY_LENGTH + IV_LENGTH;
	}

	private int signatureStart() {
		return jobMessage.length - SIGNATURE_LENGTH;
	}

	private byte[] bytes(int from, int length) {
		return Arrays.copyOfRange(jobMessage, from, from + length);
	}

	private static byte[] requireLength(byte[] part, int length) {
		if (part.length != length) {
			throw new IllegalArgumentException("A part of a job message has " + length + " bytes, not " + part.length
					+ ".");
		}
		return part;
	}

}
