package io.opencelium.core.invoker.legacy;

import java.nio.charset.StandardCharsets;

/**
 * Each rule must count the bytes that it adds: a small old file can give a very large invoker, and the conversion must
 * stop before that fills the memory. The count can be much too high: it also holds each pagination that the second pass
 * removes, and each placeholder that a default value replaces.
 */
final class SizeLimit {

	private final long maxBytes;

	private long counted;

	private boolean passed;

	SizeLimit(long maxBytes) {
		this.maxBytes = maxBytes;
	}

	boolean add(long bytes) {
		if (bytes > maxBytes - counted) {
			passed = true;
		}
		else if (!passed) {
			counted += bytes;
		}
		return !passed;
	}

	boolean passed() {
		return passed;
	}

	static long bytesOf(String text) {
		return text.getBytes(StandardCharsets.UTF_8).length;
	}

}
