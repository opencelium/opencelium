package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Set;

import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.execution.request.RequestUrl;

/**
 * The URL of a node, divided into the parts that {@link RequestRules} examines: the username and the password before
 * the host, the {@code :name} parts of the path, and the names in the query string.
 * <p>
 * Core does not know the text of a reference or of a placeholder before a run, so no character of it divides the URL.
 * For example, the colon in <code>{#webhook.body.$['a:b']}</code> starts no password and no {@code :name}. The reader
 * goes through the URL a fixed number of times, because a URL can have megabytes.
 */
final class NodeUrl {

	/** The start of the username, of the password and of the host. */
	private static final String HOST_START = "//";

	/** The characters that end the scheme and the host. */
	private static final String HOST_ENDS = "/?#";

	private static final char SLASH = '/';

	private static final char AT = '@';

	private static final char COLON = ':';

	private static final char QUERY_START = '?';

	private static final char FRAGMENT_START = '#';

	private static final char PARAMETER_END = '&';

	private static final char EQUALS = '=';

	private static final char OPENING_BRACE = '{';

	/** This character divides no URL, and it is in no name of the path. */
	private static final char WITHOUT_EFFECT = '.';

	private static final String ESCAPE_WITHOUT_EFFECT = String.valueOf(WITHOUT_EFFECT)
		.repeat(NodeRules.ESCAPED_REFERENCE_START.length());

	private final String text;

	private final BitSet runValues;

	/**
	 * The URL with {@value #WITHOUT_EFFECT} in place of each character that a run replaces, of each escaped start of a
	 * reference and of each other opening brace. The last 2 are plain text: the number signs of the escape start no
	 * fragment, and the brace starts no placeholder. The outline has the length of the URL, so an index in it is also an
	 * index in the URL.
	 */
	private final String outline;

	/**
	 * @param text      the URL as the node gives it
	 * @param runValues the index of each character of the URL that is in a reference or in a placeholder, whose text a
	 *                  run gives
	 */
	NodeUrl(String text, BitSet runValues) {
		StringBuilder outline = new StringBuilder(
				text.replace(NodeRules.ESCAPED_REFERENCE_START, ESCAPE_WITHOUT_EFFECT)
					.replace(OPENING_BRACE, WITHOUT_EFFECT));
		runValues.stream().forEach(i -> outline.setCharAt(i, WITHOUT_EFFECT));
		this.text = text;
		this.runValues = runValues;
		this.outline = outline.toString();
	}

	/**
	 * Tells if the URL has a username or a password without a part that a run gives. An empty username and an empty
	 * password are no credential. A colon with a backslash before it also divides them, because the request has only the
	 * colon. In a URL without {@code //} before its path, a reference or a placeholder gives the start of the URL, and
	 * the text after it can still be a password. A URL with more than 2 slashes before the host has no correct host, but
	 * its credential must not stay in the workflow either.
	 */
	boolean hasClearTextCredential() {
		int endOfScheme = endOfHost(0);
		int start = outline.startsWith(HOST_START, endOfScheme) ? endOfSlashes(endOfScheme) : 0;
		int at = outline.lastIndexOf(AT, endOfHost(start));
		if (at < start) {
			return false;
		}
		int colon = outline.indexOf(COLON, start, at);
		int endOfUsername = colon < 0 ? at : colon;
		return isClearText(start, endOfUsername) || isClearText(endOfUsername + 1, at);
	}

	/** @return the name of each {@code :name} in the path, each name 1 time */
	Set<String> pathNames() {
		return RequestUrl.pathNames(outline);
	}

	/**
	 * @return the name of each parameter in the query string, in the order of the URL and without its escapes; a name
	 *         that occurs 2 times is in the list 2 times, and a parameter without a name is not in it
	 */
	List<String> queryNames() {
		int fragment = outline.indexOf(FRAGMENT_START);
		int end = fragment < 0 ? outline.length() : fragment;
		int query = outline.indexOf(QUERY_START, 0, end);
		List<String> names = new ArrayList<>();
		int from = query < 0 ? end : query + 1;
		while (from < end) {
			int separator = outline.indexOf(PARAMETER_END, from, end);
			int endOfParameter = separator < 0 ? end : separator;
			int equals = outline.indexOf(EQUALS, from, endOfParameter);
			int endOfName = equals < 0 ? endOfParameter : equals;
			if (endOfName > from) {
				names.add(PlaceholderText.withoutEscapes(text.substring(from, endOfName)));
			}
			from = endOfParameter + 1;
		}
		return names;
	}

	/** @return the index of the first character from the index that is no slash; else the length */
	private int endOfSlashes(int from) {
		int i = from;
		while (i < outline.length() && outline.charAt(i) == SLASH) {
			i++;
		}
		return i;
	}

	/** @return the index of the first character from the index that ends the scheme or the host; else the length */
	private int endOfHost(int from) {
		int i = from;
		while (i < outline.length() && HOST_ENDS.indexOf(outline.charAt(i)) < 0) {
			i++;
		}
		return i;
	}

	/** @return {@code true} when the part is not empty and a run gives no character of it */
	private boolean isClearText(int from, int to) {
		int runValue = runValues.nextSetBit(from);
		return from < to && (runValue < 0 || runValue >= to);
	}

}
