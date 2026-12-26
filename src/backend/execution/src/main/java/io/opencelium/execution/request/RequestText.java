package io.opencelium.execution.request;

import java.io.Writer;

/**
 * The text of 1 part of a request, the URL or the body, which a caller makes piece by piece. Each piece counts for the
 * size of the request before the text gets it. It is a {@link Writer}, so that the JSON library can write into it.
 */
final class RequestText extends Writer {

	private final StringBuilder text = new StringBuilder();

	private final RequestBytes size;

	/** @param size counts the bytes of the request, also of its other parts */
	RequestText(RequestBytes size) {
		this.size = size;
	}

	/** @throws RequestSizeException when the request is too large with this piece */
	@Override
	public RequestText append(CharSequence piece) {
		size.add(piece);
		text.append(piece);
		return this;
	}

	/** @throws RequestSizeException when the request is too large with this character */
	@Override
	public RequestText append(char character) {
		size.add(character);
		text.append(character);
		return this;
	}

	/** @throws RequestSizeException when the request is too large with this character */
	RequestText appendCodePoint(int codePoint) {
		return Character.isBmpCodePoint(codePoint) ? append((char) codePoint)
				: append(Character.highSurrogate(codePoint)).append(Character.lowSurrogate(codePoint));
	}

	/** @throws RequestSizeException when the request is too large with these characters */
	@Override
	public void write(char[] characters, int offset, int length) {
		size.add(characters, offset, length);
		text.append(characters, offset, length);
	}

	@Override
	public void flush() {
		// The text has each piece already.
	}

	@Override
	public void close() {
		// The text stays, and nothing else is open.
	}

	/** @return the text with each piece until now */
	String text() {
		return text.toString();
	}

	/** Only the length: the text can hold a credential. */
	@Override
	public String toString() {
		return "RequestText[characters=" + text.length() + "]";
	}

}
