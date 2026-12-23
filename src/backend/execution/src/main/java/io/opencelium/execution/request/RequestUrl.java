package io.opencelium.execution.request;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.PlaceholderText;

/**
 * The text of the URL of a request with the values of a connector. A placeholder gives the value of its item, a
 * backslash before an opening brace or a colon gives that character, and each {@code :name} in the path that names a
 * path parameter gives the value of that parameter. The reader of the placeholders and the escapes is
 * {@link PlaceholderText}. The check of a workflow finds the names in the path of a URL with this class too, so that it
 * names the same path parameters as the request.
 * <p>
 * The path starts at the first slash outside a placeholder that is not a part of {@code //}, and it ends at the first
 * question mark outside a placeholder. A {@code :name} is a colon, an ASCII letter and then the longest run of ASCII
 * letters, digits and underscores. A colon before another character, a colon that a backslash escapes and a colon in a
 * placeholder are plain text, and so is a {@code :name} that names no path parameter. The URL is read once from left to
 * right, and the text between 2 path parameters goes to {@link PlaceholderText} as 1 piece, so that no placeholder and
 * no escape is cut.
 */
public final class RequestUrl {

	private static final char ESCAPE = '\\';

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final char COLON = ':';

	private static final char SLASH = '/';

	/** The start of the host. These 2 slashes start no path. */
	private static final String HOST_START = "//";

	private static final char QUESTION_MARK = '?';

	private static final char UNDERSCORE = '_';

	private RequestUrl() {
	}

	/**
	 * @param url the URL of a request, with its placeholders and escapes
	 * @return the name of each {@code :name} in the path, each name 1 time, in the order of the path; empty when the
	 *         path has none
	 */
	public static Set<String> pathNames(String url) {
		Set<String> names = new LinkedHashSet<>();
		int colon = nextName(url, startOfPath(url));
		while (colon >= 0) {
			int end = endOfName(url, colon + 1);
			names.add(url.substring(colon + 1, end));
			colon = nextName(url, end);
		}
		return names;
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
		int copied = 0;
		int colon = nextName(url, startOfPath(url));
		while (colon >= 0) {
			int end = endOfName(url, colon + 1);
			String value = pathValues.get(url.substring(colon + 1, end));
			if (value != null) {
				filled.append(PlaceholderText.replacePlaceholders(url.substring(copied, colon), itemValue))
					.append(pathCopy.apply(value));
				copied = end;
			}
			colon = nextName(url, end);
		}
		return filled.append(PlaceholderText.replacePlaceholders(url.substring(copied), itemValue)).toString();
	}

	/** @return the index after the first slash of the path; the length of the URL when it has no path */
	private static int startOfPath(String url) {
		int i = 0;
		while (i < url.length() && url.charAt(i) != QUESTION_MARK) {
			if (url.startsWith(HOST_START, i)) {
				i += HOST_START.length();
			}
			else if (url.charAt(i) == SLASH) {
				return i + 1;
			}
			else {
				i = next(url, i);
			}
		}
		return url.length();
	}

	/**
	 * @param from an index in the path
	 * @return the index of the colon of the first {@code :name} from the index to the end of the path; -1 without one
	 */
	private static int nextName(String url, int from) {
		int i = from;
		while (i < url.length() && url.charAt(i) != QUESTION_MARK) {
			if (url.charAt(i) == COLON && i + 1 < url.length() && isAsciiLetter(url.charAt(i + 1))) {
				return i;
			}
			i = next(url, i);
		}
		return -1;
	}

	/**
	 * @return the index after the escape, the placeholder or the other character at the index; the length of the URL
	 *         for an opening brace without a closing brace
	 */
	private static int next(String url, int i) {
		char character = url.charAt(i);
		if (character == ESCAPE && i + 1 < url.length() && isEscapable(url.charAt(i + 1))) {
			return i + 2;
		}
		if (character == OPEN) {
			int close = url.indexOf(CLOSE, i + 1);
			return close < 0 ? url.length() : close + 1;
		}
		return i + 1;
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
