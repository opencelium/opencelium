package io.opencelium.execution.path;

import java.util.Map;
import java.util.StringTokenizer;

/** The external system decides the length of the value: 1 pass, no regular expression, a check at each character. */
final class LinkHeaderReader {

	private static final String RELATION = "rel";

	private static final String ANCHOR = "anchor";

	private static final String SPACES = " \t";

	private static final char URL_START = '<';

	private static final char LINK_END = ',';

	private static final char PARAMETER_START = ';';

	private static final char VALUE_START = '=';

	private static final char QUOTE = '"';

	private static final char ESCAPE = '\\';

	private final String value;

	private final EvaluationGuard guard;

	private int next;

	private LinkHeaderReader(String value, EvaluationGuard guard) {
		this.value = value;
		this.guard = guard;
	}

	static void read(String value, Map<String, Object> urls, EvaluationGuard guard) {
		new LinkHeaderReader(value, guard).addTo(urls);
	}

	private void addTo(Map<String, Object> urls) {
		// The list of a header can have empty elements, so a comma can also come before the first link.
		skip(SPACES + LINK_END);
		while (accept(URL_START)) {
			String url = textUntil(">");
			if (!accept('>')) {
				return;
			}
			StringTokenizer types = new StringTokenizer(relationTypes(), SPACES);
			while (types.hasMoreTokens()) {
				guard.check();
				urls.putIfAbsent(types.nextToken(), url);
			}
			skip(SPACES + LINK_END);
		}
	}

	private String relationTypes() {
		String types = null;
		boolean ofAnotherResource = false;
		skip(SPACES);
		while (accept(PARAMETER_START)) {
			skip(SPACES);
			String name = textUntil(SPACES + VALUE_START + PARAMETER_START + LINK_END);
			skip(SPACES);
			String text = accept(VALUE_START) ? parameterValue() : "";
			if (types == null && RELATION.equalsIgnoreCase(name)) {
				types = text;
			}
			// By RFC 8288, a link with this parameter belongs to another resource than the response.
			ofAnotherResource |= ANCHOR.equalsIgnoreCase(name);
			skip(SPACES);
		}
		return types == null || ofAnotherResource ? "" : types;
	}

	private String parameterValue() {
		skip(SPACES);
		return accept(QUOTE) ? quotedText() : textUntil("" + PARAMETER_START + LINK_END);
	}

	private String quotedText() {
		StringBuilder text = new StringBuilder();
		while (hasNext() && !accept(QUOTE)) {
			if (!accept(ESCAPE) || hasNext()) {
				text.append(value.charAt(next));
				next++;
			}
		}
		return text.toString();
	}

	private String textUntil(String ends) {
		int start = next;
		while (hasNext() && ends.indexOf(value.charAt(next)) < 0) {
			next++;
		}
		return value.substring(start, next);
	}

	private void skip(String characters) {
		while (hasNext() && characters.indexOf(value.charAt(next)) >= 0) {
			next++;
		}
	}

	private boolean accept(char character) {
		if (!hasNext() || value.charAt(next) != character) {
			return false;
		}
		next++;
		return true;
	}

	private boolean hasNext() {
		guard.check();
		return next < value.length();
	}

}
