package io.opencelium.execution.request;

import java.io.Writer;

/**
 * The text of the body of 1 request, which a {@link BodyWriter} makes part by part. Each part counts for the size of the
 * request before the text gets it. It is a {@link Writer}, so that the JSON library can write into it.
 */
final class BodyText extends Writer {

	private final StringBuilder text = new StringBuilder();

	private final RequestBytes size;

	/** @param size counts the bytes of the request, also of its other parts */
	BodyText(RequestBytes size) {
		this.size = size;
	}

	/**
	 * Examines a text before its encoding, as {@link RequestBytes#examine(String)} does.
	 *
	 * @throws RequestSizeException when the request is too large with this text
	 */
	String examine(String part) {
		return size.examine(part);
	}

	/** @throws RequestSizeException when the request is too large with this part */
	@Override
	public BodyText append(CharSequence part) {
		size.add(part);
		text.append(part);
		return this;
	}

	/** @throws RequestSizeException when the request is too large with this character */
	@Override
	public BodyText append(char character) {
		size.add(character);
		text.append(character);
		return this;
	}

	/** @throws RequestSizeException when the request is too large with this character */
	BodyText appendCodePoint(int codePoint) {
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
		// The text has each part already.
	}

	@Override
	public void close() {
		// The text stays, and nothing else is open.
	}

	/** @return the text of the body with each part until now */
	String text() {
		return text.toString();
	}

	/** Only the length: the text can hold a credential. */
	@Override
	public String toString() {
		return "BodyText[characters=" + text.length() + "]";
	}

}
