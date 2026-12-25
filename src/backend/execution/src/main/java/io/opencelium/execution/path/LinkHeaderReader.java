package io.opencelium.execution.path;

import java.util.Map;
import java.util.StringTokenizer;

/**
 * Reads the links in 1 value of the header {@code Link}, for example {@code </items?page=2>; rel="next"}, as the standard
 * for this header (RFC 8288) tells. A comma and a semicolon divide the value only outside a URL and outside a quoted text.
 * At an incorrect part the read ends, and the links before it stay. A link with the parameter {@code anchor} belongs to
 * another resource than the response, so it has no effect.
 * <p>
 * The external system decides the length of the value, so the class goes through it 1 time, without a regular expression,
 * and it checks the limits of the evaluation at each character.
 */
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

	/** The index of the next character. */
	private int next;

	private LinkHeaderReader(String value, EvaluationGuard guard) {
		this.value = value;
		this.guard = guard;
	}

	/**
	 * @param value the value of 1 header {@code Link}
	 * @param urls  gets the URL of each link by its relation types, as the header has it. A URL that is there stays, so the
	 *              first link with a relation type counts.
	 * @param guard the limits of the evaluation, of the thread that calls the method
	 */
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

	/**
	 * @return the value of the first parameter {@code rel} of the link; empty when the link has none, and when it belongs
	 *         to another resource
	 */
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
			ofAnotherResource |= ANCHOR.equalsIgnoreCase(name);
			skip(SPACES);
		}
		return types == null || ofAnotherResource ? "" : types;
	}

	private String parameterValue() {
		skip(SPACES);
		return accept(QUOTE) ? quotedText() : textUntil("" + PARAMETER_START + LINK_END);
	}

	/** @return the text up to its closing quote, or up to the end of the header without one */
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

	/** @return the text before the first of these characters, or before the end of the header */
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

	/** Goes after the next character when it is this one. */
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
