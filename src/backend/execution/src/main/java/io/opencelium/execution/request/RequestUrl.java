package io.opencelium.execution.request;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * The check of a workflow in core uses this class too, because the check and the request must find the same path
 * parameters.
 */
public final class RequestUrl {

	private static final char ESCAPE = '\\';

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final char COLON = ':';

	private static final char SLASH = '/';

	private static final String HOST_START = "//";

	private static final char QUESTION_MARK = '?';

	private static final char UNDERSCORE = '_';

	private RequestUrl() {
	}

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

	/** The position at which the path starts: {@link #pathNames} finds no name before it. */
	public static int endOfHost(String url) {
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

	static boolean isEscapable(char character) {
		return character == OPEN || character == COLON;
	}

}
