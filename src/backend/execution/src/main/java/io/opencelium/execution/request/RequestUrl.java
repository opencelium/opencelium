package io.opencelium.execution.request;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * The reader of the {@code :name} parts in the URL of a request. Each {@code :name} in the path that names a path
 * parameter gives the value of that parameter. The caller says what the text around these parts gives. The check of a
 * workflow finds the names in the path of a URL with this class too, so that it names the same path parameters as the
 * request.
 * <p>
 * The path starts at the first slash outside a placeholder that is not a part of {@code //}, and it ends at the first
 * question mark outside a placeholder. A placeholder starts at an opening brace that no backslash escapes, and it ends at
 * the next closing brace, or at the end of the URL without one. {@link NodeUrlText} thus escapes each other brace of a
 * node before the class reads the URL. A {@code :name} is a colon, an ASCII letter and then the longest run of ASCII
 * letters, digits and underscores. A colon before another character, a colon that a backslash escapes and a colon in a
 * placeholder are plain text, and so is a {@code :name} that names no path parameter. The URL is read once from left to
 * right, and the text between 2 path parameters is 1 piece, so that no placeholder and no escape is cut.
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
	 * @return the name of each {@code :name} in the path, each name 1 time, in the order of the path; empty when the
	 *         path has none
	 */
	public static Set<String> pathNames(String url) {
		return pathCopies(url).keySet();
	}

	static Map<String, Integer> pathCopies(String url) {
		Map<String, Integer> copies = new LinkedHashMap<>();
		int colon = nextName(url, endOfHost(url));
		while (colon >= 0) {
			int end = endOfName(url, colon + 1);
			copies.merge(url.substring(colon + 1, end), 1, Integer::sum);
			colon = nextName(url, end);
		}
		return copies;
	}

	static String fill(String url, UnaryOperator<String> otherText, Map<String, String> pathValues,
			UnaryOperator<String> pathCopy) {
		StringBuilder filled = new StringBuilder(url.length());
		int copied = 0;
		int colon = nextName(url, endOfHost(url));
		while (colon >= 0) {
			int end = endOfName(url, colon + 1);
			String value = pathValues.get(url.substring(colon + 1, end));
			if (value != null) {
				filled.append(otherText.apply(url.substring(copied, colon))).append(pathCopy.apply(value));
				copied = end;
			}
			colon = nextName(url, end);
		}
		return filled.append(otherText.apply(url.substring(copied))).toString();
	}

	/**
	 * @return the index of the slash that starts the path, or else of the question mark that starts the query; the length
	 *         of a URL that has none of them. The value of a placeholder before it can also have a path.
	 */
	static int endOfHost(String url) {
		int i = 0;
		while (i < url.length() && url.charAt(i) != QUESTION_MARK) {
			if (url.startsWith(HOST_START, i)) {
				i += HOST_START.length();
			}
			else if (url.charAt(i) == SLASH) {
				return i;
			}
			else {
				i = next(url, i);
			}
		}
		return i;
	}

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
	static boolean isEscapable(char character) {
		return character == OPEN || character == COLON;
	}

}
