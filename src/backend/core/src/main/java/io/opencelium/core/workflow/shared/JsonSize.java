package io.opencelium.core.workflow.shared;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/**
 * Counts the bytes and does not write the text, because no rule has examined a patched workflow yet: a JSON writer uses
 * recursion, so very many levels overflow its stack, and it refuses half of a surrogate pair. The count must not use
 * recursion.
 */
public final class JsonSize {

	private static final int ENDS = 2;

	private JsonSize() {
	}

	public static boolean isLargerThan(long maxBytes, Object value) {
		return countedUpTo(maxBytes, value) > maxBytes;
	}

	public static long of(@Nullable Object value) {
		return countedUpTo(Long.MAX_VALUE, value);
	}

	private static long countedUpTo(long maxBytes, @Nullable Object value) {
		long bytes = 0;
		Deque<Iterator<?>> open = new ArrayDeque<>();
		open.push(Collections.singletonList(value).iterator());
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
		return bytes;
	}

	private static int commas(int parts) {
		return Math.max(0, parts - 1);
	}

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
