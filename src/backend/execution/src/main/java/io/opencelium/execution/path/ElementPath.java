package io.opencelium.execution.path;

import java.util.Optional;

/// The 2 parts of a JSONPath at its first `[*]`, filter or slice: the list that it names, and the path in each element
/// of this list.
public record ElementPath(String list, String inElement) {

	private static final String ROOT = "$";

	private static final char POINT = '.';

	private static final char ALL = '*';

	private static final char OPEN_BRACKET = '[';

	private static final char CLOSE_BRACKET = ']';

	private static final String FILTER_START = "?";

	private static final char SLICE = ':';

	public static Optional<ElementPath> of(String jsonPath) {
		PathQuotes quotes = new PathQuotes();
		for (int i = ROOT.length(); i < jsonPath.length(); i++) {
			char character = jsonPath.charAt(i);
			if (quotes.next(character)) {
				continue;
			}
			int end = -1;
			if (character == ALL && jsonPath.charAt(i - 1) == POINT) {
				end = i + 1;
			}
			else if (character == OPEN_BRACKET) {
				end = endOfASelector(jsonPath, i);
			}
			if (end > 0) {
				return Optional.of(new ElementPath(jsonPath.substring(0, end), ROOT + jsonPath.substring(end)));
			}
		}
		return Optional.empty();
	}

	/// Gives -1 when the bracket names 1 place or a list of names.
	private static int endOfASelector(String jsonPath, int open) {
		PathQuotes quotes = new PathQuotes();
		int depth = 0;
		for (int i = open; i < jsonPath.length(); i++) {
			char character = jsonPath.charAt(i);
			if (quotes.next(character)) {
				continue;
			}
			if (character == OPEN_BRACKET) {
				depth++;
			}
			else if (character == CLOSE_BRACKET && --depth == 0) {
				return isASelector(jsonPath.substring(open + 1, i).strip()) ? i + 1 : -1;
			}
		}
		return -1;
	}

	private static boolean isASelector(String content) {
		if (content.startsWith(FILTER_START) || content.equals(String.valueOf(ALL))) {
			return true;
		}
		boolean aQuotedName = content.startsWith("'") || content.startsWith("\"");
		return !aQuotedName && content.indexOf(SLICE) >= 0;
	}

	/// Only the class: a path can hold a credential, for example in a filter.
	@Override
	public String toString() {
		return "ElementPath[]";
	}

}
