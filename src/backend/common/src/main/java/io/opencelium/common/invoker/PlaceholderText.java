package io.opencelium.common.invoker;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

public record PlaceholderText(String text) {

	public enum Outcome {

		CORRECT,

		INCORRECT_PLACEHOLDER,

		UNKNOWN_ITEM,

		/**
		 * The scan stops at its start, because its end depends on the quotes of its path. So nothing after it is
		 * examined.
		 */
		STEP_REFERENCE

	}

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final char ESCAPE = '\\';

	private static final char COLON = ':';

	private static final char RESERVED_START = '#';

	/**
	 * Unicode counts U+0085 as white space, but {@link Character#isWhitespace(int)} and
	 * {@link Character#isSpaceChar(int)} do not.
	 */
	private static final int NEXT_LINE = 0x85;

	public PlaceholderText {
		Objects.requireNonNull(text, "text");
		Outcome outcome = scan(text, null, null, null);
		if (outcome == Outcome.INCORRECT_PLACEHOLDER || outcome == Outcome.STEP_REFERENCE) {
			throw incorrectPlaceholder();
		}
	}

	public static Outcome examine(String text, Set<String> itemNames) {
		Objects.requireNonNull(itemNames, "itemNames");
		return scan(text, itemNames, null, null);
	}

	public static boolean isItemName(String name) {
		return isItemName(name, 0, name.length());
	}

	/**
	 * Does not examine the item name, so that the check of a file shows an incorrect placeholder and not an incorrect
	 * type.
	 */
	static boolean isOnePlaceholderForm(String text) {
		int last = text.length() - 1;
		if (last < 1 || text.charAt(0) != OPEN || text.charAt(last) != CLOSE) {
			return false;
		}
		for (int i = 1; i < last; i++) {
			if (text.charAt(i) == OPEN || text.charAt(i) == CLOSE) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Without a list, because a text of megabytes can have millions of placeholders. For an incorrect text, the action
	 * can get some names before the exception.
	 */
	public static void forEachName(String text, Consumer<String> action) {
		Objects.requireNonNull(text, "text");
		Objects.requireNonNull(action, "action");
		Outcome outcome = scan(text, null, action, null);
		if (outcome == Outcome.INCORRECT_PLACEHOLDER || outcome == Outcome.STEP_REFERENCE) {
			throw incorrectPlaceholder();
		}
	}

	/** Never reads a replacement again, so a brace in a value is plain text. */
	public static String replacePlaceholders(String text, Function<String, String> replacement) {
		Objects.requireNonNull(text, "text");
		Objects.requireNonNull(replacement, "replacement");
		StringBuilder replaced = new StringBuilder(text.length());
		Outcome outcome = scan(text, null, null, new Replacing(replaced, replacement));
		if (outcome == Outcome.INCORRECT_PLACEHOLDER || outcome == Outcome.STEP_REFERENCE) {
			throw incorrectPlaceholder();
		}
		return replaced.toString();
	}

	public static String withoutEscapes(String text) {
		Objects.requireNonNull(text, "text");
		StringBuilder plain = new StringBuilder(text.length());
		int length = text.length();
		int i = 0;
		while (i < length) {
			char character = text.charAt(i);
			if (character == ESCAPE && i + 1 < length && isEscapable(text.charAt(i + 1))) {
				plain.append(text.charAt(i + 1));
				i += 2;
			}
			else {
				plain.append(character);
				i++;
			}
		}
		return plain.toString();
	}

	/**
	 * For a text of a workflow, in which a brace without a correct placeholder is plain text. In an invoker file, it is
	 * an error.
	 */
	public static BitSet positionsIn(String text) {
		Objects.requireNonNull(text, "text");
		BitSet positions = new BitSet();
		int length = text.length();
		int i = 0;
		while (i < length) {
			char character = text.charAt(i);
			if (character == ESCAPE && i + 1 < length && isEscapable(text.charAt(i + 1))) {
				i += 2;
				continue;
			}
			int close = character == OPEN ? closingBrace(text, i) : -1;
			if (close >= 0 && isItemName(text, i + 1, close)) {
				positions.set(i, close + 1);
				i = close + 1;
			}
			else {
				i++;
			}
		}
		return positions;
	}

	public static int endOfItemName(String text, int start) {
		return endOfItemName(text, start, text.length());
	}

	public List<String> names() {
		List<String> names = new ArrayList<>();
		scan(text, null, names::add, null);
		return List.copyOf(names);
	}

	@Override
	public String toString() {
		return "PlaceholderText[text=" + ModelSupport.masked(text) + "]";
	}

	private static Outcome scan(String text, Set<String> itemNames, Consumer<String> names, Replacing replacing) {
		Outcome outcome = Outcome.CORRECT;
		int length = text.length();
		int i = 0;
		while (i < length) {
			char character = text.charAt(i);
			if (character == ESCAPE && i + 1 < length && isEscapable(text.charAt(i + 1))) {
				if (replacing != null) {
					replacing.text().append(text.charAt(i + 1));
				}
				i += 2;
			}
			else if (character == OPEN) {
				if (i + 1 < length && text.charAt(i + 1) == RESERVED_START) {
					return Outcome.STEP_REFERENCE;
				}
				int close = closingBrace(text, i);
				if (close < 0 || !isItemName(text, i + 1, close)) {
					return Outcome.INCORRECT_PLACEHOLDER;
				}
				boolean lookUp = itemNames != null && outcome == Outcome.CORRECT;
				if (lookUp || names != null || replacing != null) {
					String name = text.substring(i + 1, close);
					if (names != null) {
						names.accept(name);
					}
					if (replacing != null) {
						replacing.text().append(Objects.requireNonNull(replacing.values().apply(name), "replacement"));
					}
					if (lookUp && !itemNames.contains(name)) {
						outcome = Outcome.UNKNOWN_ITEM;
					}
				}
				i = close + 1;
			}
			else {
				if (replacing != null) {
					replacing.text().append(character);
				}
				i++;
			}
		}
		return outcome;
	}

	private record Replacing(StringBuilder text, Function<String, String> values) {

	}

	private static int closingBrace(String text, int open) {
		for (int i = open + 1; i < text.length(); i++) {
			char character = text.charAt(i);
			if (character == CLOSE) {
				return i;
			}
			if (character == OPEN) {
				return -1;
			}
		}
		return -1;
	}

	private static boolean isItemName(String text, int from, int to) {
		return from < to && endOfItemName(text, from, to) == to;
	}

	private static int endOfItemName(String text, int from, int to) {
		if (from < to && text.charAt(from) == RESERVED_START) {
			return from;
		}
		int i = from;
		while (i < to && !isForbiddenInItemName(text.codePointAt(i))) {
			i += Character.charCount(text.codePointAt(i));
		}
		return i;
	}

	private static boolean isEscapable(char character) {
		return character == OPEN || character == COLON;
	}

	private static boolean isForbiddenInItemName(int codePoint) {
		return codePoint == OPEN || codePoint == CLOSE || Character.isWhitespace(codePoint)
				|| Character.isSpaceChar(codePoint) || codePoint == NEXT_LINE;
	}

	/** Without the text, because the value of a header can hold a credential. */
	private static IllegalArgumentException incorrectPlaceholder() {
		return new IllegalArgumentException("The text has an incorrect placeholder or a step reference.");
	}

}
