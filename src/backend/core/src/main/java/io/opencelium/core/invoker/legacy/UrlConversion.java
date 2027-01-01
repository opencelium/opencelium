package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.opencelium.core.invoker.model.XmlElement;
import io.opencelium.core.invoker.names.OldQuery;

final class UrlConversion {

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final char SLASH = '/';

	private static final char COLON = ':';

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
		int queryStart = OldQuery.startOf(text);
		path(queryStart < 0 ? text : text.substring(0, queryStart));
		if (queryStart >= 0) {
			OldQuery.streamOf(text.substring(queryStart + 1))
				.takeWhile(_ -> !limit.passed())
				.forEach(this::queryParameter);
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
		int close = OldQuery.closingBrace(path, open);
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

	private void queryParameter(OldQuery.Pair pair) {
		String name = pair.name();
		String value = queryValue(pair.oldValue());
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

	/** A name has no placeholders in the invoker format, so only a value gets a backslash before a brace. */
	private String queryValue(String old) {
		String decoded = BraceEscape.escaped(old, itemNames, OldQuery::decoded);
		return decoded != null ? decoded : BraceEscape.escaped(old, itemNames);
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
