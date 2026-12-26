package io.opencelium.execution.request;

/**
 * Counts the bytes of 1 request in UTF-8, part by part, and refuses the part that goes above the largest size of the
 * request. The object is for the thread that builds the request.
 */
final class RequestBytes {

	/** The bytes that each header counts besides its name and its value. */
	private static final int BYTES_OF_A_HEADER = 400;

	/** The bytes that the request can still get. */
	private long remaining;

	/** @param max the most bytes of the request */
	RequestBytes(long max) {
		this.remaining = max;
	}

	/**
	 * Counts a part of the request.
	 *
	 * @param part the part as it goes into the request
	 * @throws RequestSizeException when the request is too large with this part
	 */
	void add(CharSequence part) {
		// Each character has 1 byte or more, so a part with too many characters needs no count.
		if (part.length() > remaining) {
			throw new RequestSizeException();
		}
		long bytes = 0;
		for (int i = 0; i < part.length(); i++) {
			bytes += bytesOf(part.charAt(i));
		}
		take(bytes);
	}

	/**
	 * Counts 1 character.
	 *
	 * @throws RequestSizeException when the request is too large with this character
	 */
	void add(char character) {
		take(bytesOf(character));
	}

	/** Counts the characters of an array as {@link #add(CharSequence)} does. */
	void add(char[] characters, int offset, int length) {
		long bytes = 0;
		for (int i = offset; i < offset + length; i++) {
			bytes += bytesOf(characters[i]);
		}
		take(bytes);
	}

	/**
	 * Counts a header: its name, its value and {@value #BYTES_OF_A_HEADER} bytes.
	 *
	 * @throws RequestSizeException when the request is too large with this header
	 */
	void addHeader(String name, String value) {
		add(name);
		add(value);
		take(BYTES_OF_A_HEADER);
	}

	private void take(long bytes) {
		if (bytes > remaining) {
			throw new RequestSizeException();
		}
		remaining -= bytes;
	}

	/** A character of 4 bytes is 2 surrogates, and each of them counts 2 bytes. */
	private static int bytesOf(char character) {
		if (character < 0x80) {
			return 1;
		}
		return character < 0x800 || Character.isSurrogate(character) ? 2 : 3;
	}

}
