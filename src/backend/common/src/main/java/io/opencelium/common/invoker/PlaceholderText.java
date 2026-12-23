package io.opencelium.common.invoker;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * A text of an invoker file that can hold placeholders: the URL of a request, the value of a header, and the default
 * value of a parameter or of a field. A placeholder is an item name between an opening and a closing brace, and it
 * names an item of the config. An item name is not empty, has no brace and no white space character, and does not start
 * with {@code #}. A backslash before an opening brace or a colon gives that character, which then is no part of a
 * placeholder; a backslash before another character, and a closing brace without an opening brace, are plain text.
 * <p>
 * An opening brace that no backslash escapes, followed by {@code #}, starts a step reference
 * <code>{#stepId.path}</code>. It is no placeholder, and this class does not read it: the end of a step reference
 * depends on the quotes of its path, so the scan stops at its start. A step reference occurs only in the text of an
 * item, so the record holds no text with one.
 * <p>
 * The constructor refuses a text with an incorrect placeholder, an opening brace without a closing brace or a
 * placeholder with an incorrect item name, and a text with a step reference, with an {@link IllegalArgumentException}.
 * The message of the refusal holds no part of the text, and the text of the record shows no content of it, because a
 * header value can hold a credential.
 * <p>
 * A file can hold a text of megabytes, so each operation reads the text once, from left to right, and builds no
 * collection of the placeholders unless it must give them. The static {@link #examine(String, Set)} gives the result
 * without a list and without an exception, and the static {@link #forEachName(String, Consumer)} gives the item names
 * 1 at a time without a list: a reader of many texts, for example a check of a file, uses these 2 and not the
 * constructor and not {@link #names()}. The static {@link #replacePlaceholders(String, Function)} builds the text with
 * the values of the items, as a request of a connector needs it. The static {@link #positionsIn(String)} finds the
 * placeholders of a text that can also hold other braces, for example a header of a node of a workflow. The static
 * {@link #endOfItemName(String, int)} finds the end of 1 item name, for a reader of a text in which a placeholder is only
 * a part.
 *
 * @param text the text as the file gives it
 */
public record PlaceholderText(String text) {

	/** The result of the examination of a text against the items of a config. */
	public enum Outcome {

		/** Each placeholder is correct and names an item; the text can have no placeholder. */
		CORRECT,

		/** The text has an incorrect placeholder, also when it has a placeholder that names no item. */
		INCORRECT_PLACEHOLDER,

		/** Each placeholder is correct, and at least 1 names no item. */
		UNKNOWN_ITEM,

		/**
		 * The text has a step reference: an opening brace that no backslash escapes, followed by {@code #}. An item
		 * name never starts with {@code #}, so this is never a placeholder, also when the step reference is
		 * incomplete. The reader stops there, because the end of a step reference depends on the quotes of its path,
		 * and a text outside an item never holds one. It decides the result over a placeholder that names no item
		 * before it; an incorrect placeholder before it decides the result over it.
		 */
		STEP_REFERENCE

	}

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final char ESCAPE = '\\';

	private static final char COLON = ':';

	private static final char RESERVED_START = '#';

	private static final int NEXT_LINE = 0x85;

	public PlaceholderText {
		Objects.requireNonNull(text, "text");
		Outcome outcome = scan(text, null, null, null);
		if (outcome == Outcome.INCORRECT_PLACEHOLDER || outcome == Outcome.STEP_REFERENCE) {
			throw incorrectPlaceholder();
		}
	}

	/**
	 * Examines a text with 1 scan, in 1 pass over the text: it builds no list and throws no exception. It stops at the
	 * first incorrect placeholder and at the start of the first step reference, and else it goes to the end of the
	 * text, because a later placeholder can still be incorrect, and an incorrect placeholder decides the result.
	 *
	 * @param text      a text of an invoker file
	 * @param itemNames the names of the items of the config
	 * @return {@link Outcome#INCORRECT_PLACEHOLDER} when a placeholder before the first step reference is incorrect,
	 *         else {@link Outcome#STEP_REFERENCE} when the text has a step reference, else
	 *         {@link Outcome#UNKNOWN_ITEM} when a placeholder names an item that {@code itemNames} lacks, else
	 *         {@link Outcome#CORRECT}
	 */
	public static Outcome examine(String text, Set<String> itemNames) {
		Objects.requireNonNull(itemNames, "itemNames");
		return scan(text, itemNames, null, null);
	}

	/**
	 * @param name a text that a placeholder can hold between its braces
	 * @return {@code true} when the text is an item name: it is not empty, has no brace and no white space character,
	 *         and does not start with {@code #}. A white space character is a space, a tab, a line break, a no-break
	 *         space or any other character that Unicode counts as white space.
	 */
	public static boolean isItemName(String name) {
		return isItemName(name, 0, name.length());
	}

	/**
	 * The form of a text that stands for 1 value, for example for a number: an opening brace, characters without a
	 * brace, and a closing brace, and nothing around them. The characters between the braces are not examined, so an
	 * incorrect item name is also of this form, and the constructor of this record gives the error for it.
	 *
	 * @param text a text without spaces around it
	 * @return {@code true} when the text has the form of 1 placeholder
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
	 * Gives the item name of each placeholder of a text to an action, in the order of the text, 1 at a time. It reads
	 * the text once, from left to right, with the same rules as {@link #examine(String, Set)} and the constructor, and
	 * it builds no list: a text of megabytes with millions of placeholders needs no memory for the names.
	 * <p>
	 * The text has no incorrect placeholder and no step reference, so {@code examine} gives {@link Outcome#CORRECT} or
	 * {@link Outcome#UNKNOWN_ITEM} for it. For another text the method throws an {@link IllegalArgumentException} whose
	 * message holds no part of the text. The reader stops at the first incorrect placeholder or at the start of the
	 * first step reference, so the action can already have got the names of the placeholders before it.
	 *
	 * @param text   a text of an invoker file
	 * @param action the action that gets the item name of each placeholder
	 * @throws IllegalArgumentException when the text has an incorrect placeholder or a step reference
	 */
	public static void forEachName(String text, Consumer<String> action) {
		Objects.requireNonNull(text, "text");
		Objects.requireNonNull(action, "action");
		Outcome outcome = scan(text, null, action, null);
		if (outcome == Outcome.INCORRECT_PLACEHOLDER || outcome == Outcome.STEP_REFERENCE) {
			throw incorrectPlaceholder();
		}
	}

	/**
	 * The text with each placeholder replaced by a value and each escape replaced by its character, for example the URL
	 * of a request with the values of a connector. The reader is the one of {@link #examine(String, Set)}: it goes from
	 * left to right, once, and it refuses what the constructor refuses. A backslash before an opening brace or a colon
	 * gives that character, a backslash before another character stays, and the replacement of a placeholder is not
	 * read again, so a brace in a value is plain text.
	 *
	 * @param text        a text of an invoker file
	 * @param replacement gives the text for the item name of a placeholder; it is called once for each placeholder, in
	 *                    the order of the text, and it must not give {@code null}
	 * @return the text with the replacements
	 * @throws IllegalArgumentException when the text has an incorrect placeholder or a step reference; the message
	 *                                  holds no part of the text
	 * @throws NullPointerException     when the replacement gives {@code null}
	 */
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

	/**
	 * The text without its escapes, for example the default value of a public item as a connector keeps it. A
	 * backslash before an opening brace or a colon gives that character. A backslash before another character, and a
	 * backslash at the end, are plain text and stay. The reader goes from left to right, as {@link #examine} does.
	 *
	 * @param text a text of an invoker file
	 * @return the text with each escaped character in place of its escape
	 */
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
	 * Finds the placeholders of a text in which each other brace is plain text, for example a header of a node of a
	 * workflow. A text of an invoker file with an opening brace that starts no correct placeholder is incorrect; here
	 * the reader goes past that brace and continues. Each other rule is the one of {@link #examine(String, Set)}, also
	 * the rule of an escape. The reader goes from left to right and reads each character a fixed number of times.
	 *
	 * @param text a text that can hold placeholders
	 * @return the index of each character of each placeholder, with its 2 braces; empty when the text has no
	 *         placeholder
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

	/**
	 * Finds the end of 1 item name, for a reader of a text in which a placeholder is only a part. A correct placeholder
	 * has its closing brace there, and an incorrect one has its first incorrect character there.
	 *
	 * @param text  a text with a placeholder
	 * @param start the index after the opening brace of the placeholder
	 * @return the index of the first character that an item name cannot have there: a brace, a white space character as
	 *         {@link #isItemName(String)} describes it, or a {@code #} at the start; the length of the text when it has
	 *         none. It is the start when no item name starts there.
	 */
	public static int endOfItemName(String text, int start) {
		return endOfItemName(text, start, text.length());
	}

	/** @return the item name of each placeholder, in the order of the text; empty when the text has no placeholder */
	public List<String> names() {
		List<String> names = new ArrayList<>();
		scan(text, null, names::add, null);
		return List.copyOf(names);
	}

	@Override
	public String toString() {
		return "PlaceholderText[text=" + ModelSupport.masked(text) + "]";
	}

	/**
	 * The one reader of the text. It reads from left to right, once. A backslash before an opening brace or a colon is
	 * an escape and the reader goes past both characters; so in {@code \\{url}} the first backslash is plain text and
	 * the second one escapes the brace. An opening brace followed by {@code #} starts a step reference, and the reader
	 * stops there. Another opening brace starts a placeholder, which ends at the next closing brace and must not hold
	 * an opening brace. It stops at the first incorrect placeholder.
	 *
	 * @param itemNames the items of the config, to find a placeholder that names none; {@code null} when the caller
	 *                  does not look for it
	 * @param names     the action that gets the item name of each placeholder, in the order of the text; {@code null}
	 *                  when the caller needs no name
	 * @param replacing the text that the reader builds, with each escape as its character and each placeholder as its
	 *                  replacement; {@code null} when the caller needs no new text. After a result other than
	 *                  {@link Outcome#CORRECT} and {@link Outcome#UNKNOWN_ITEM}, the text is incomplete.
	 */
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

	/**
	 * The text that {@link #scan} builds.
	 *
	 * @param text   the text so far
	 * @param values gives the replacement of a placeholder by its item name
	 */
	private record Replacing(StringBuilder text, Function<String, String> values) {

	}

	/**
	 * @return the index of the closing brace of the placeholder that opens at the index; -1 when the text has no
	 *         closing brace after it, or has an opening brace before the closing brace
	 */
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

	/** The item name rule for the characters from the index {@code from} up to, but not including, {@code to}. */
	private static boolean isItemName(String text, int from, int to) {
		return from < to && endOfItemName(text, from, to) == to;
	}

	/**
	 * @return the index of the first character, from the index {@code from}, that an item name cannot have there;
	 *         {@code to} when no character before it is incorrect
	 */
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

	/** The message names no part of the text. */
	private static IllegalArgumentException incorrectPlaceholder() {
		return new IllegalArgumentException("The text has an incorrect placeholder or a step reference.");
	}

}
