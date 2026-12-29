package io.opencelium.core.invoker.legacy;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.opencelium.core.invoker.model.XmlCharacters;
import io.opencelium.core.invoker.model.XmlElement;

final class UrlConversion {

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final char SLASH = '/';

	private static final char COLON = ':';

	private static final char QUESTION_MARK = '?';

	private static final char AMPERSAND = '&';

	private static final char EQUALS = '=';

	private static final char REPLACEMENT_CHARACTER = '\uFFFD';

	private static final String ESCAPED_OPEN = "\\{";

	private static final String ESCAPED_COLON = "\\:";

	private static final String PARAM = "param";

	private static final String PATH = "path";

	private static final String QUERY = "query";

	/** The bytes of {@code <param name="" in="path"/>}. */
	private static final int PATH_PARAMETER_MARKUP = 26;

	/** The bytes of {@code <param name="" in="query"/>}. */
	private static final int QUERY_MARKUP = 27;

	/** The bytes of {@code <param name="" in="query"></param>}. */
	private static final int QUERY_MARKUP_WITH_VALUE = 34;

	private final XmlElement endpoint;

	private final Set<String> itemNames;

	private final SizeLimit limit;

	private final StringBuilder url = new StringBuilder();

	private final List<XmlElement> params = new ArrayList<>();

	private final Set<String> pathNames = new HashSet<>();

	private boolean renamed;

	UrlConversion(XmlElement endpoint, Set<String> itemNames, SizeLimit limit) {
		this.endpoint = endpoint;
		this.itemNames = itemNames;
		this.limit = limit;
	}

	Url convert() {
		String text = endpoint.text().strip();
		int queryStart = queryStart(text);
		path(queryStart < 0 ? text : text.substring(0, queryStart));
		if (queryStart >= 0) {
			query(text, queryStart + 1);
		}
		return new Url(url.toString(), params, renamed);
	}

	private void path(String path) {
		boolean inPath = false;
		int i = 0;
		while (i < path.length() && !limit.passed()) {
			char character = path.charAt(i);
			if (character == OPEN) {
				i = brace(path, i, inPath);
			}
			else if (character == SLASH) {
				// The 2 slashes after a scheme do not start the path.
				boolean authority = !inPath && i + 1 < path.length() && path.charAt(i + 1) == SLASH;
				inPath = inPath || !authority;
				url.append(authority ? "//" : "/");
				i += authority ? 2 : 1;
			}
			else {
				if (character == COLON && inPath) {
					url.append(ESCAPED_COLON);
				}
				else {
					url.append(character);
				}
				i++;
			}
		}
	}

	private int brace(String path, int open, boolean inPath) {
		int close = BraceEscape.closingBrace(path, open);
		String name = close < 0 ? "" : path.substring(open + 1, close);
		if (!name.isEmpty() && itemNames.contains(name)) {
			url.append(OPEN).append(name).append(CLOSE);
			return close + 1;
		}
		if (!name.isEmpty() && inPath) {
			pathParameter(name);
			return close + 1;
		}
		url.append(ESCAPED_OPEN);
		return open + 1;
	}

	private void pathParameter(String name) {
		String parameter = permitted(name);
		renamed |= !parameter.equals(name);
		url.append(COLON).append(parameter);
		if (pathNames.add(parameter) && limit.add(PATH_PARAMETER_MARKUP + SizeLimit.bytesOf(parameter))) {
			params.add(param(parameter, PATH, ""));
		}
	}

	private void query(String text, int from) {
		int start = from;
		while (start <= text.length() && !limit.passed()) {
			int end = text.indexOf(AMPERSAND, start);
			if (end < 0) {
				end = text.length();
			}
			queryParameter(text.substring(start, end));
			start = end + 1;
		}
	}

	private void queryParameter(String pair) {
		int equals = pair.indexOf(EQUALS);
		String oldName = equals < 0 ? pair : pair.substring(0, equals);
		if (oldName.isEmpty()) {
			return;
		}
		String name = queryName(oldName);
		String value = equals < 0 ? "" : queryValue(pair.substring(equals + 1));
		long markup = value.isEmpty() ? QUERY_MARKUP : QUERY_MARKUP_WITH_VALUE;
		if (limit.add(markup + SizeLimit.bytesOf(name) + SizeLimit.bytesOf(value))) {
			params.add(param(name, QUERY, value));
		}
	}

	private XmlElement param(String name, String place, String value) {
		return new ElementBuilder(PARAM, endpoint.line()).attribute("name", name)
			.attribute("in", place)
			.text(value)
			.build();
	}

	/** A name has no placeholders in the invoker format, so a brace in it gets no backslash. */
	private static String queryName(String old) {
		String decoded = decoded(old);
		return decoded != null ? decoded : old;
	}

	private String queryValue(String old) {
		String decoded = BraceEscape.escaped(old, itemNames, UrlConversion::decoded);
		return decoded != null ? decoded : BraceEscape.escaped(old, itemNames);
	}

	/**
	 * A plus sign must stay, but {@code URLDecoder} reads it as a space. For bytes that are not UTF-8 it gives U+FFFD
	 * without an error, and the character would be lost. A text with a character that XML 1.0 cannot hold stays encoded,
	 * because core could not write the invoker file.
	 */
	private static String decoded(String text) {
		if (text.indexOf('%') < 0) {
			return text;
		}
		String decoded;
		try {
			decoded = URLDecoder.decode(text.replace("+", "%2B"), StandardCharsets.UTF_8);
		}
		catch (IllegalArgumentException incorrectSequence) {
			return null;
		}
		return decoded.indexOf(REPLACEMENT_CHARACTER) < 0 && XmlCharacters.holdsOnly(decoded) ? decoded : null;
	}

	private static int queryStart(String text) {
		int i = 0;
		while (i < text.length()) {
			char character = text.charAt(i);
			if (character == QUESTION_MARK) {
				return i;
			}
			int close = character == OPEN ? BraceEscape.closingBrace(text, i) : -1;
			i = close < 0 ? i + 1 : close + 1;
		}
		return -1;
	}

	private static String permitted(String name) {
		StringBuilder permitted = new StringBuilder(name.length());
		name.codePoints().forEach(character -> permitted.append(isPermitted(character) ? (char) character : '_'));
		return permitted.toString();
	}

	private static boolean isPermitted(int character) {
		return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z'
				|| character >= '0' && character <= '9' || character == '_';
	}

	record Url(String url, List<XmlElement> params, boolean renamed) {

		Url {
			params = List.copyOf(params);
		}

	}

}
