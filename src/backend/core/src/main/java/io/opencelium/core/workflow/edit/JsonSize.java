package io.opencelium.core.workflow.edit;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The size of a JSON value as a JSON text in UTF-8 without spaces. The class counts the bytes and does not write the
 * text, because no rule has examined a patched workflow yet: a JSON writer uses recursion, so a value with very many
 * levels overflows its stack, and it refuses a text with half of a surrogate pair. The count uses no recursion.
 */
final class JsonSize {

	/** The bytes around an object, a list or a text: 2 brackets, 2 braces or 2 quotes. */
	private static final int ENDS = 2;

	private JsonSize() {
	}

	/**
	 * @param maxBytes the limit
	 * @param value    a JSON value, but not {@code null}
	 * @return {@code true} when the JSON text of the value has more bytes than the limit; the count stops there
	 */
	static boolean isLargerThan(long maxBytes, Object value) {
		long bytes = 0;
		Deque<Iterator<?>> open = new ArrayDeque<>();
		open.push(List.of(value).iterator());
		while (!open.isEmpty() && bytes <= maxBytes) {
			if (!open.peek().hasNext()) {
				open.pop();
				continue;
			}
			switch (open.peek().next()) {
				case Map<?, ?> object -> {
					bytes += ENDS + commas(object.size()) + bytesOfTheKeys(object);
					open.push(object.values().iterator());
				}
				case List<?> list -> {
					bytes += ENDS + commas(list.size());
					open.push(list.iterator());
				}
				case String text -> bytes += bytesOf(text);
				case null -> bytes += "null".length();
				case Object numberOrBoolean -> bytes += numberOrBoolean.toString().length();
			}
		}
		return bytes > maxBytes;
	}

	private static int commas(int parts) {
		return Math.max(0, parts - 1);
	}

	/** Each key with the colon after it. */
	private static long bytesOfTheKeys(Map<?, ?> object) {
		return object.keySet().stream().mapToLong(key -> bytesOf((String) key) + 1).sum();
	}

	private static long bytesOf(String text) {
		return ENDS + text.chars().mapToLong(JsonSize::bytesOf).sum();
	}

	/** A character above U+FFFF has 4 bytes, and it is 2 characters of Java, so each of these 2 counts 2 bytes. */
	private static int bytesOf(int character) {
		if (character < ' ') {
			return "\b\t\n\f\r".indexOf(character) >= 0 ? 2 : 6;
		}
		if (character < 0x80) {
			return character == '"' || character == '\\' ? 2 : 1;
		}
		return character < 0x800 || Character.isSurrogate((char) character) ? 2 : 3;
	}

}
