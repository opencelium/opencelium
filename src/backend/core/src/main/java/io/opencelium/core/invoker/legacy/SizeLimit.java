package io.opencelium.core.invoker.legacy;

import java.nio.charset.StandardCharsets;

/**
 * The count of the bytes that the converter adds to the XML form of the converted invoker, against the limit of the
 * size of that form. The count is never larger than the XML form, so a count above the limit tells that the XML form
 * is above it too, and the converter can stop before it builds the rest of the converted invoker. A conversion makes 1
 * object. It is not safe for use by several threads.
 */
final class SizeLimit {

	private final long maxBytes;

	private long counted;

	private boolean passed;

	/** @param maxBytes the largest size of the XML form of the converted invoker in bytes */
	SizeLimit(long maxBytes) {
		this.maxBytes = maxBytes;
	}

	/**
	 * Adds bytes to the count. The count passes the limit only when it is larger than the limit; a count that is the
	 * limit does not pass it. After the count passed the limit, a later call adds nothing.
	 *
	 * @param bytes the number of bytes that the converter adds to the XML form
	 * @return {@code true} when the count is still at most the limit
	 */
	boolean add(long bytes) {
		if (bytes > maxBytes - counted) {
			passed = true;
		}
		else if (!passed) {
			counted += bytes;
		}
		return !passed;
	}

	/** @return {@code true} when the count passed the limit */
	boolean passed() {
		return passed;
	}

	/** @return the number of bytes of the text in UTF-8, as the XML form holds it, without an escape */
	static long bytesOf(String text) {
		return text.getBytes(StandardCharsets.UTF_8).length;
	}

}
