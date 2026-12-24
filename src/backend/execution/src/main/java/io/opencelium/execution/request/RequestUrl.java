package io.opencelium.execution.request;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * The reader of the {@code :name} parts in the URL of a request. Each {@code :name} in the path that names a path
 * parameter gives the value of that parameter. The caller says what the text around these parts gives and how to read a
 * brace, because only the URL of a connector has placeholders. The check of a workflow finds the names in the path of a
 * URL with this class too, so that it names the same path parameters as the request.
 * <p>
 * The path starts at the first slash outside a placeholder that is not a part of {@code //}, and it ends at the first
 * question mark outside a placeholder. A {@code :name} is a colon, an ASCII letter and then the longest run of ASCII
 * letters, digits and underscores. A colon before another character, a colon that a backslash escapes and a colon in a
 * placeholder are plain text, and so is a {@code :name} that names no path parameter. The URL is read once from left to
 * right, and the text between 2 path parameters is 1 piece, so that no placeholder and no escape is cut.
 */
public final class RequestUrl {

	/** What an opening brace is that no backslash escapes. */
	enum Braces {

		/** The start of a placeholder, which ends at the next closing brace, or at the end of the URL without one. */
		PLACEHOLDER,

		/** Plain text, as each closing brace: the URL has no placeholder, and a brace hides no {@code :name}. */
		PLAIN_TEXT

	}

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
		return pathCopies(url, Braces.PLACEHOLDER).keySet();
	}

	/**
	 * @param url    the URL of a request, with its placeholders and escapes
	 * @param braces what a brace of the URL is
	 * @return how many times the path has each {@code :name}, by name, in the order of the path
	 */
	static Map<String, Integer> pathCopies(String url, Braces braces) {
		Map<String, Integer> copies = new LinkedHashMap<>();
		int colon = nextName(url, startOfPath(url, braces), braces);
		while (colon >= 0) {
			int end = endOfName(url, colon + 1);
			copies.merge(url.substring(colon + 1, end), 1, Integer::sum);
			colon = nextName(url, end, braces);
		}
		return copies;
	}

	/**
	 * @param url        the URL of a request, or its part from the path on, with its placeholders and escapes
	 * @param braces     what a brace of the URL is
	 * @param otherText  takes each piece of the URL around the path parameters, with its placeholders and escapes, and
	 *                   gives the text that goes into the URL
	 * @param pathValues the text of each path parameter that has a value, by parameter name
	 * @param pathCopy   takes the text of a path parameter before each copy of it goes into the URL, and gives the text
	 *                   that goes in, encoded for a URL path; the path can name 1 parameter many times, so the caller can
	 *                   refuse a copy here
	 * @return the URL with the values of the path parameters
	 * @throws IllegalArgumentException when {@code otherText} refuses a piece, or when {@code pathCopy} refuses a copy
	 */
	static String fill(String url, Braces braces, UnaryOperator<String> otherText, Map<String, String> pathValues,
			UnaryOperator<String> pathCopy) {
		StringBuilder filled = new StringBuilder(url.length());
		int copied = 0;
		int colon = nextName(url, startOfPath(url, braces), braces);
		while (colon >= 0) {
			int end = endOfName(url, colon + 1);
			String value = pathValues.get(url.substring(colon + 1, end));
			if (value != null) {
				filled.append(otherText.apply(url.substring(copied, colon))).append(pathCopy.apply(value));
				copied = end;
			}
			colon = nextName(url, end, braces);
		}
		return filled.append(otherText.apply(url.substring(copied))).toString();
	}

	/** @return the index after the first slash of the path; the length of the URL when it has no path */
	private static int startOfPath(String url, Braces braces) {
		int i = 0;
		while (i < url.length() && url.charAt(i) != QUESTION_MARK) {
			if (url.startsWith(HOST_START, i)) {
				i += HOST_START.length();
			}
			else if (url.charAt(i) == SLASH) {
				return i + 1;
			}
			else {
				i = next(url, i, braces);
			}
		}
		return url.length();
	}

	/**
	 * @param from an index in the path
	 * @return the index of the colon of the first {@code :name} from the index to the end of the path; -1 without one
	 */
	private static int nextName(String url, int from, Braces braces) {
		int i = from;
		while (i < url.length() && url.charAt(i) != QUESTION_MARK) {
			if (url.charAt(i) == COLON && i + 1 < url.length() && isAsciiLetter(url.charAt(i + 1))) {
				return i;
			}
			i = next(url, i, braces);
		}
		return -1;
	}

	/**
	 * @return the index after the escape, the placeholder or the other character at the index; the length of the URL
	 *         for a placeholder without a closing brace
	 */
	private static int next(String url, int i, Braces braces) {
		char character = url.charAt(i);
		if (character == ESCAPE && i + 1 < url.length() && isEscapable(url.charAt(i + 1))) {
			return i + 2;
		}
		if (character == OPEN && braces == Braces.PLACEHOLDER) {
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
