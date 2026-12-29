package io.opencelium.execution.request;

final class RequestBytes {

	/** An estimate, so that many small headers count too: a header needs more memory than its text. */
	private static final int BYTES_OF_A_HEADER = 400;

	private long remaining;

	RequestBytes(long max) {
		this.remaining = max;
	}

	void add(CharSequence part) {
		if (part.length() > remaining) {
			throw new RequestSizeException();
		}
		long bytes = 0;
		for (int i = 0; i < part.length(); i++) {
			bytes += bytesOf(part.charAt(i));
		}
		take(bytes);
	}

	void add(char character) {
		take(bytesOf(character));
	}

	void add(char[] characters, int offset, int length) {
		long bytes = 0;
		for (int i = offset; i < offset + length; i++) {
			bytes += bytesOf(characters[i]);
		}
		take(bytes);
	}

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

	private static int bytesOf(char character) {
		if (character < 0x80) {
			return 1;
		}
		// A character of 4 bytes is 2 surrogates.
		return character < 0x800 || Character.isSurrogate(character) ? 2 : 3;
	}

}
