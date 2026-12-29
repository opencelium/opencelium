package io.opencelium.execution.request;

import java.io.Writer;

final class RequestText extends Writer {

	private final StringBuilder text = new StringBuilder();

	private final RequestBytes size;

	RequestText(RequestBytes size) {
		this.size = size;
	}

	@Override
	public RequestText append(CharSequence piece) {
		size.add(piece);
		text.append(piece);
		return this;
	}

	@Override
	public RequestText append(char character) {
		size.add(character);
		text.append(character);
		return this;
	}

	RequestText appendCodePoint(int codePoint) {
		return Character.isBmpCodePoint(codePoint) ? append((char) codePoint)
				: append(Character.highSurrogate(codePoint)).append(Character.lowSurrogate(codePoint));
	}

	@Override
	public void write(char[] characters, int offset, int length) {
		size.add(characters, offset, length);
		text.append(characters, offset, length);
	}

	@Override
	public void flush() {
	}

	@Override
	public void close() {
	}

	String text() {
		return text.toString();
	}

	/** Only the length, because the text can hold a credential. */
	@Override
	public String toString() {
		return "RequestText[characters=" + text.length() + "]";
	}

}
