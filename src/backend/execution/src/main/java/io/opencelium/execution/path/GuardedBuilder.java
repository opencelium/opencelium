package io.opencelium.execution.path;

/**
 * Calculates what {@link StringBuilder} allocates for a larger buffer, and for a buffer with 2 bytes for each character
 * at the first character that needs them. The result must never be less than the real memory.
 */
final class GuardedBuilder {

	private static final char LAST_CHARACTER_OF_1_BYTE = 0xFF;

	private static final long BYTES_OF_AN_OBJECT = 32;

	private final StringBuilder text = new StringBuilder();

	private final EvaluationGuard guard;

	private long bytesOfACharacter = 1;

	GuardedBuilder(EvaluationGuard guard) {
		this.guard = guard;
	}

	boolean append(char[] buffer, int offset, int length) {
		boolean isFirstWith2Bytes = bytesOfACharacter == 1 && needs2Bytes(buffer, offset, length);
		if (guard.hasStopped(bytesToAppend(length, isFirstWith2Bytes))) {
			return false;
		}
		text.append(buffer, offset, length);
		if (isFirstWith2Bytes) {
			bytesOfACharacter = 2;
		}
		return true;
	}

	private static boolean needs2Bytes(char[] buffer, int offset, int length) {
		for (int i = offset; i < offset + length; i++) {
			if (buffer[i] > LAST_CHARACTER_OF_1_BYTE) {
				return true;
			}
		}
		return false;
	}

	private long bytesToAppend(int length, boolean isFirstWith2Bytes) {
		long characters = (long) text.length() + length;
		long capacity = text.capacity();
		long bytes = 0;
		if (characters > capacity) {
			capacity = Math.max(2 * capacity + 2, characters);
			bytes += BYTES_OF_AN_OBJECT + capacity * bytesOfACharacter;
		}
		if (isFirstWith2Bytes) {
			bytes += BYTES_OF_AN_OBJECT + capacity * 2;
		}
		return bytes;
	}

	int length() {
		return text.length();
	}

	String complete() {
		guard.checkBefore(2 * BYTES_OF_AN_OBJECT + text.length() * bytesOfACharacter);
		return text.toString();
	}

}
