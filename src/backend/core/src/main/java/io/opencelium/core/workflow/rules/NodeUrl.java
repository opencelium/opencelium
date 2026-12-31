package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Supplier;

import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.execution.request.RequestUrl;

/** A URL can have megabytes and very many parameters, so no method may go through the full URL for each parameter. */
final class NodeUrl {

	private static final String HOST_START = "//";

	private static final String HOST_ENDS = "/?#";

	private static final char SLASH = '/';

	private static final char AT = '@';

	private static final char COLON = ':';

	private static final char QUERY_START = '?';

	private static final char FRAGMENT_START = '#';

	private static final char PARAMETER_END = '&';

	private static final char EQUALS = '=';

	private static final char OPENING_BRACE = '{';

	/** Must divide no URL and must be in no {@code :name}. */
	private static final char WITHOUT_EFFECT = '.';

	private static final String ESCAPE_WITHOUT_EFFECT = String.valueOf(WITHOUT_EFFECT)
		.repeat(NodeRules.ESCAPED_REFERENCE_START.length());

	private final String text;

	private final BitSet runValues;

	/**
	 * A run gives the text at {@link #runValues}, so these characters divide no URL: the colon in
	 * <code>{#webhook.body.$['a:b']}</code> starts no password. Each other brace is plain text, but {@link RequestUrl}
	 * would read it as the start of a placeholder. An index in the outline is also an index in the URL.
	 */
	private final String outline;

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
	 * Without {@code //}, a reference or a placeholder gives the start of the URL, and a password can still come after
	 * it. A URL with more than 2 slashes has no correct host, but core must not store its credential either.
	 */
	boolean hasClearTextCredential() {
		int endOfScheme = endOfHost(0);
		int start = outline.startsWith(HOST_START, endOfScheme) ? endOfSlashes(endOfScheme) : 0;
		int at = outline.lastIndexOf(AT, endOfHost(start));
		if (at < start) {
			return false;
		}
		// Also a colon with a backslash before it: the request has only the colon, so a password can come after it.
		int colon = outline.indexOf(COLON, start, at);
		int endOfUsername = colon < 0 ? at : colon;
		return isClearText(start, endOfUsername) || isClearText(endOfUsername + 1, at);
	}

	Set<String> pathNames() {
		return RequestUrl.pathNames(outline);
	}

	List<String> queryNames() {
		List<String> names = new ArrayList<>();
		anyQueryParameter((name, _) -> {
			names.add(name);
			return false;
		});
		return names;
	}

	/**
	 * The text of a value is made only when the test asks for it, so a URL with very many parameters needs no memory for
	 * their values.
	 */
	boolean anyQueryParameter(BiPredicate<String, Supplier<String>> test) {
		int fragment = outline.indexOf(FRAGMENT_START);
		int end = fragment < 0 ? outline.length() : fragment;
		int query = outline.indexOf(QUERY_START, 0, end);
		int from = query < 0 ? end : query + 1;
		while (from < end) {
			int separator = outline.indexOf(PARAMETER_END, from, end);
			int endOfParameter = separator < 0 ? end : separator;
			int equals = outline.indexOf(EQUALS, from, endOfParameter);
			int endOfName = equals < 0 ? endOfParameter : equals;
			int startOfValue = equals < 0 ? endOfParameter : equals + 1;
			if (endOfName > from && test.test(PlaceholderText.withoutEscapes(text.substring(from, endOfName)),
					() -> text.substring(startOfValue, endOfParameter))) {
				return true;
			}
			from = endOfParameter + 1;
		}
		return false;
	}

	private int endOfSlashes(int from) {
		int i = from;
		while (i < outline.length() && outline.charAt(i) == SLASH) {
			i++;
		}
		return i;
	}

	private int endOfHost(int from) {
		int i = from;
		while (i < outline.length() && HOST_ENDS.indexOf(outline.charAt(i)) < 0) {
			i++;
		}
		return i;
	}

	private boolean isClearText(int from, int to) {
		int runValue = runValues.nextSetBit(from);
		return from < to && (runValue < 0 || runValue >= to);
	}

}
