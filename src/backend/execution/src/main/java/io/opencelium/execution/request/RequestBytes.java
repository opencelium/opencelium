package io.opencelium.execution.request;

/**
 * Counts the bytes of 1 request in UTF-8, part by part, and refuses the part that goes above the largest size of the
 * request. The caller counts a part before it keeps the part, so it never has the full text of a request that is too
 * large. The object is for the thread that builds the request.
 */
final class RequestBytes {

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
		// Without this examination, the count would read the full text of a part that is much too large.
		examine(part);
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
	 * Examines a text before its encoding, and counts nothing. An encoding never makes a text shorter, so a text with more
	 * characters than the bytes that remain is too large in each form.
	 *
	 * @param text a text whose encoded form goes into the request later
	 * @return the same text
	 * @throws RequestSizeException when the request is too large with this text
	 */
	String examine(String text) {
		examine((CharSequence) text);
		return text;
	}

	private void examine(CharSequence text) {
		if (text.length() > remaining) {
			throw new RequestSizeException();
		}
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
