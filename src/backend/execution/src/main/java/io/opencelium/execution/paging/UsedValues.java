package io.opencelium.execution.paging;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.Set;

/**
 * The next values that the requests of 1 list already had. A list can have very many pages with a long value in each of
 * them, so the object keeps a digest of 32 bytes for each value and not the value.
 */
final class UsedValues {

	private final Set<ByteBuffer> digests = new HashSet<>();

	/**
	 * @param value the text of a next value; 2 values are equal when their texts are equal
	 * @return {@code false} when a request of the list already had the value
	 */
	boolean add(String value) {
		return digests.add(ByteBuffer.wrap(digestOf(value)));
	}

	private static byte[] digestOf(String value) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
		}
		catch (NoSuchAlgorithmException missing) {
			throw new IllegalStateException("Each JVM has SHA-256.", missing);
		}
	}

}
