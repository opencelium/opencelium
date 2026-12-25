package io.opencelium.common.transport;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Optional;
import java.util.function.Function;

/**
 * The parts of the bytes of a job message in the format {@value #FORMAT}. Core joins them and the engine splits them, and
 * this class is the only place with their order and their lengths. The parts follow each other without a length between
 * them, because only the start and the data have no fixed length:
 * <ol>
 * <li>the {@link JobMessageStart}</li>
 * <li>the public key that the sender made for this job message, {@value #SENDER_KEY_LENGTH} bytes</li>
 * <li>the encrypted key of the run with its tag, {@value #ENCRYPTED_KEY_LENGTH} bytes</li>
 * <li>the IV of the data, {@value #IV_LENGTH} bytes</li>
 * <li>the encrypted data with its tag</li>
 * <li>the signature of all bytes before it, {@value #SIGNATURE_LENGTH} bytes</li>
 * </ol>
 * The class encrypts and examines nothing: it only knows where each part is.
 */
public final class JobMessageParts {

	/** The format number of this order, and of the JSON form of the data. */
	public static final int FORMAT = 1;

	/** The number of bytes of the IV of the data. */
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

	/**
	 * Joins the parts to the bytes of a job message.
	 *
	 * @param start        the start with the format number {@value #FORMAT}
	 * @param senderKey    the public key of the sender
	 * @param encryptedKey the encrypted key of the run with its tag
	 * @param iv           the IV of the data
	 * @param data         the encrypted data with its tag
	 * @param signer       makes the signature of the bytes that it gets
	 * @return the complete bytes
	 * @throws IllegalArgumentException when the start has another format number, or a part has not its length
	 */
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

	/**
	 * Splits the bytes of a job message, which can be changed or damaged. The parts are not proven: the caller examines the
	 * signature before it uses another part.
	 *
	 * @return the parts; nothing when the bytes have no start, when their format number is not {@value #FORMAT}, and when
	 *         they are too short for the parts with a fixed length
	 */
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

	/** @return the bytes that the signature proves: each part before it */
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
