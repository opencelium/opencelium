package io.opencelium.core.invoker.legacy;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.opencelium.core.invoker.XmlElement;

/**
 * The conversion of the old element {@code endpoint} into the URL of a request and its parameters. The old URL has the
 * query string, which the URL of the invoker format does not have, so the rules are:
 * <ul>
 * <li>The path part starts at the first {@code /} that is outside a placeholder and is not a part of {@code //}, and it
 * ends at the first {@code ?} outside a placeholder. In the path part, a <code>{x}</code> that names no item becomes
 * {@code :x} and the path parameter {@code x}, and each character of {@code x} that a path parameter name does not
 * permit becomes {@code _}. A path parameter occurs once, also when the path names it more than once. A {@code :} in
 * the path part becomes <code>\:</code>, so that it is no start of a path parameter.</li>
 * <li>Each pair of the query string becomes a query parameter: the text before the first {@code =} is its name, and the
 * text after it is its default value, decoded. A pair without {@code =}, and a pair with an empty value, has no default
 * value, and a pair without a name is dropped. The decoding replaces each {@code %XX} sequence and keeps {@code +} as it
 * is. It applies to the text between the placeholders of items, so a placeholder is read in the old text and never in
 * the decoded one. When the decoding of a value fails, because a {@code %} sequence is not correct or the decoded text
 * has a character that XML 1.0 cannot hold, the value stays as its old text.</li>
 * <li>Each other <code>{</code> that does not start the placeholder of an item becomes <code>\{</code>, also in a
 * default value and also in the text before the path, and also a <code>{</code> that the decoding of a value gives. The
 * placeholder of an item is a name between braces that an item of the old file has.</li>
 * </ul>
 * The parameters get the line of the old endpoint, because they have no old part. Each parameter counts against the size
 * limit of the conversion with at least the bytes that its element has in the XML form: its fixed markup, its name and
 * its default value. The conversion stops at the first parameter after the count passed the limit. A conversion makes 1
 * object: it holds the URL and the parameters that it has made.
 */
final class UrlConversion {

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final char SLASH = '/';

	private static final char COLON = ':';

	private static final char QUESTION_MARK = '?';

	private static final char AMPERSAND = '&';

	private static final char EQUALS = '=';

	private static final String ESCAPED_OPEN = "\\{";

	private static final String ESCAPED_COLON = "\\:";

	private static final String PARAM = "param";

	private static final String PATH = "path";

	private static final String QUERY = "query";

	/** The bytes of {@code <param name="" in="path"/>}, an element without a default value. */
	private static final int PATH_PARAMETER_MARKUP = 26;

	/** The bytes of {@code <param name="" in="query"/>}. */
	private static final int QUERY_MARKUP = 27;

	/** The bytes of {@code <param name="" in="query"></param>}, an element with a default value. */
	private static final int QUERY_MARKUP_WITH_VALUE = 34;

	private final XmlElement endpoint;

	private final Set<String> itemNames;

	private final SizeLimit limit;

	private final StringBuilder url = new StringBuilder();

	private final List<XmlElement> params = new ArrayList<>();

	private final Set<String> pathNames = new HashSet<>();

	private boolean renamed;

	/**
	 * @param endpoint  the old element {@code endpoint}
	 * @param itemNames the names of the items of the old file
	 * @param limit     the count of the bytes that the conversion adds to the XML form
	 */
	UrlConversion(XmlElement endpoint, Set<String> itemNames, SizeLimit limit) {
		this.endpoint = endpoint;
		this.itemNames = itemNames;
		this.limit = limit;
	}

	/**
	 * @return the URL without the query string, the parameters (the path parameters in the order of the path, then the
	 *         query parameters in the order of the query), and whether a path parameter name had a character that is
	 *         not permitted; the parameters are incomplete when the count passed the size limit
	 */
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

	/** @return the index in the path after the part that the brace at the index {@code open} gave to the URL */
	private int brace(String path, int open, boolean inPath) {
		int close = closingBrace(path, open);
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
		String name = equals < 0 ? pair : pair.substring(0, equals);
		if (name.isEmpty()) {
			return;
		}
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

	/**
	 * @param old the text after the {@code =} of a query pair, as the old file has it
	 * @return the default value: the old text with the decoded text between its placeholders of items, and each
	 *         <code>{</code> outside a placeholder as <code>\{</code>; the old text without the decoding when the
	 *         decoding of the value fails
	 */
	private String queryValue(String old) {
		String decoded = escaped(old, true);
		return decoded != null ? decoded : escaped(old, false);
	}

	/**
	 * @param decode {@code true} to decode the text between the placeholders of items
	 * @return the text with each placeholder of an item as it is and each other <code>{</code> as <code>\{</code>;
	 *         {@code null} when {@code decode} is {@code true} and the decoding of a part fails
	 */
	private String escaped(String text, boolean decode) {
		StringBuilder escaped = new StringBuilder(text.length());
		int plain = 0;
		int i = 0;
		while (i < text.length()) {
			int close = text.charAt(i) == OPEN ? closingBrace(text, i) : -1;
			if (close > i + 1 && itemNames.contains(text.substring(i + 1, close))) {
				if (!appendPlain(escaped, text.substring(plain, i), decode)) {
					return null;
				}
				escaped.append(text, i, close + 1);
				i = close + 1;
				plain = i;
			}
			else {
				i++;
			}
		}
		return appendPlain(escaped, text.substring(plain), decode) ? escaped.toString() : null;
	}

	/** @return {@code false} when the text must be decoded and the decoding fails; else the text is in the builder */
	private static boolean appendPlain(StringBuilder escaped, String plain, boolean decode) {
		String text = decode ? decoded(plain) : plain;
		if (text == null) {
			return false;
		}
		for (int i = 0; i < text.length(); i++) {
			char character = text.charAt(i);
			if (character == OPEN) {
				escaped.append(ESCAPED_OPEN);
			}
			else {
				escaped.append(character);
			}
		}
		return true;
	}

	/**
	 * @return the text with each correct {@code %XX} sequence replaced by its UTF-8 character, and {@code +} as it is;
	 *         {@code null} when a {@code %} sequence is not correct or the result has a character that XML 1.0 cannot
	 *         hold, which the model of an invoker could not write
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
		return decoded.codePoints().allMatch(UrlConversion::isXmlCharacter) ? decoded : null;
	}

	/** @return {@code true} for a character that XML 1.0 can hold: tab, line feed, carriage return, and the ranges */
	private static boolean isXmlCharacter(int character) {
		return character == 0x9 || character == 0xA || character == 0xD || character >= 0x20 && character <= 0xD7FF
				|| character >= 0xE000 && character <= 0xFFFD || character >= 0x10000 && character <= 0x10FFFF;
	}

	/** @return the index of the first {@code ?} that is outside a placeholder; -1 when the text has none */
	private static int queryStart(String text) {
		int i = 0;
		while (i < text.length()) {
			char character = text.charAt(i);
			if (character == QUESTION_MARK) {
				return i;
			}
			int close = character == OPEN ? closingBrace(text, i) : -1;
			i = close < 0 ? i + 1 : close + 1;
		}
		return -1;
	}

	/**
	 * @return the index of the closing brace of the placeholder that opens at the index; -1 when the text has no closing
	 *         brace after it, or has an opening brace before the closing brace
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

	/** @return the name with each character that a path parameter name does not permit as {@code _} */
	private static String permitted(String name) {
		StringBuilder permitted = new StringBuilder(name.length());
		name.codePoints().forEach(character -> permitted.append(isPermitted(character) ? (char) character : '_'));
		return permitted.toString();
	}

	/** @return {@code true} for an ASCII letter, a digit and {@code _}, which a path parameter name permits */
	private static boolean isPermitted(int character) {
		return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z'
				|| character >= '0' && character <= '9' || character == '_';
	}

	/**
	 * The converted URL of an old endpoint.
	 *
	 * @param url     the URL without the query string
	 * @param params  the elements of the parameters, with the line of the old endpoint; empty when the URL has none
	 * @param renamed {@code true} when a path parameter name had a character that is not permitted
	 */
	record Url(String url, List<XmlElement> params, boolean renamed) {

		Url {
			params = List.copyOf(params);
		}

	}

}
