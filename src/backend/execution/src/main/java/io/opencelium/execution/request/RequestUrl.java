package io.opencelium.execution.request;

import java.util.Map;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.PlaceholderText;

/**
 * The text of the URL of a request with the values of a connector. A placeholder gives the value of its item, a
 * backslash before an opening brace or a colon gives that character, and each {@code :name} in the path that names a
 * path parameter gives the value of that parameter. The reader of the placeholders and the escapes is
 * {@link PlaceholderText}.
 * <p>
 * The path starts at the first slash outside a placeholder that is not a part of {@code //}, and it ends at the first
 * question mark outside a placeholder. A {@code :name} is a colon, an ASCII letter and then the longest run of ASCII
 * letters, digits and underscores. A colon before another character, a colon that a backslash escapes and a colon in a
 * placeholder are plain text, and so is a {@code :name} that names no path parameter. The URL is read once from left to
 * right, and the text between 2 path parameters goes to {@link PlaceholderText} as 1 piece, so that no placeholder and
 * no escape is cut.
 */
final class RequestUrl {

	private static final char ESCAPE = '\\';

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final char COLON = ':';

	private static final char SLASH = '/';

	private static final char QUESTION_MARK = '?';

	private static final char UNDERSCORE = '_';

	private RequestUrl() {
	}

	/**
	 * @param url        the URL of a request as the invoker gives it, with its placeholders and escapes
	 * @param itemValue  gives the text for the item name of a placeholder; it must not give {@code null}
	 * @param pathValues the text of each path parameter that has a value, by parameter name; the caller has encoded it
	 *                   for a URL path
	 * @param pathCopy   takes the text of a path parameter before each copy of it goes into the URL, and gives the text
	 *                   that goes in; the path can name 1 parameter many times, so the caller can refuse a copy here
	 * @return the URL with the values of the items and of the path parameters
	 * @throws IllegalArgumentException when the URL has an incorrect placeholder or a step reference, or when
	 *                                  {@code pathCopy} refuses a copy; the message holds no part of the URL
	 */
	static String fill(String url, Function<String, String> itemValue, Map<String, String> pathValues,
			UnaryOperator<String> pathCopy) {
		StringBuilder filled = new StringBuilder(url.length());
		int length = url.length();
		int copied = 0;
		boolean inPath = false;
		int i = 0;
		while (i < length) {
			char character = url.charAt(i);
			if (character == ESCAPE && i + 1 < length && isEscapable(url.charAt(i + 1))) {
				i += 2;
			}
			else if (character == OPEN) {
				int close = url.indexOf(CLOSE, i + 1);
				if (close < 0) {
					break;
				}
				i = close + 1;
			}
			else if (character == QUESTION_MARK) {
				break;
			}
			else if (!inPath) {
				if (character == SLASH && i + 1 < length && url.charAt(i + 1) == SLASH) {
					i += 2;
				}
				else {
					inPath = character == SLASH;
					i++;
				}
			}
			else if (character == COLON && i + 1 < length && isAsciiLetter(url.charAt(i + 1))) {
				int end = endOfName(url, i + 2);
				String value = pathValues.get(url.substring(i + 1, end));
				if (value != null) {
					filled.append(PlaceholderText.replacePlaceholders(url.substring(copied, i), itemValue))
						.append(pathCopy.apply(value));
					copied = end;
				}
				i = end;
			}
			else {
				i++;
			}
		}
		return filled.append(PlaceholderText.replacePlaceholders(url.substring(copied), itemValue)).toString();
	}

	/** @return the index after the longest run of ASCII letters, digits and {@code _} that starts at the index */
	private static int endOfName(String url, int from) {
		int end = from;
		while (end < url.length() && isNameCharacter(url.charAt(end))) {
			end++;
		}
		return end;
	}

	private static boolean isNameCharacter(char character) {
		return isAsciiLetter(character) || character >= '0' && character <= '9' || character == UNDERSCORE;
	}

	private static boolean isAsciiLetter(char character) {
		return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z';
	}

	/** A backslash before an opening brace or a colon gives that character: it is no placeholder and no name. */
	private static boolean isEscapable(char character) {
		return character == OPEN || character == COLON;
	}

}
