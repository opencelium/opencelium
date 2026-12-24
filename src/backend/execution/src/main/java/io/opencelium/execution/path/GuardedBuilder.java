package io.opencelium.execution.path;

/**
 * Builds a text from its parts in the limits of an evaluation: it checks the limits before each step that allocates
 * memory. For the check, it calculates what the builder of Java allocates in 2 cases:
 * <ul>
 * <li>A part has no space, so the builder copies its text into a buffer of 2 times the size.</li>
 * <li>The builder has 1 byte for each character until it gets the first character that needs 2 bytes. It then copies its
 * text into a buffer with 2 bytes for each character, also when the part has space.</li>
 * </ul>
 * The calculated memory can be some bytes more than the real one, and it is never less.
 * <p>
 * The class is for 1 thread, which must be the thread of the guard.
 */
final class GuardedBuilder {

	/** The last character that needs only 1 byte. */
	private static final char LAST_CHARACTER_OF_1_BYTE = 0xFF;

	/** The most bytes of a new buffer or a new text without its characters. */
	private static final long BYTES_OF_AN_OBJECT = 32;

	private final StringBuilder text = new StringBuilder();

	private final EvaluationGuard guard;

	private long bytesOfACharacter = 1;

	/** @param guard the limits of the evaluation that needs the text */
	GuardedBuilder(EvaluationGuard guard) {
		this.guard = guard;
	}

	/**
	 * Appends the next part, but only in the limits.
	 *
	 * @return {@code false} when a limit has ended or would end with the part. The text does not get the part then, and
	 *         each later check of the guard throws the exception of the limit.
	 */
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

	/** @return the number of characters */
	int length() {
		return text.length();
	}

	/**
	 * @return the text of all parts
	 * @throws PathMemoryLimitException when the copy of the text would be above the memory limit
	 * @throws PathTimeLimitException   when the time limit has ended
	 */
	String complete() {
		// The text is a new object, and its characters are another one.
		guard.checkBefore(2 * BYTES_OF_AN_OBJECT + text.length() * bytesOfACharacter);
		return text.toString();
	}

}
