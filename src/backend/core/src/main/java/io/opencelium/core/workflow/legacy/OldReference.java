package io.opencelium.core.workflow.legacy;

import java.util.HexFormat;
import java.util.List;
import java.util.function.Predicate;

import io.opencelium.execution.path.PathQuotes;

/// The references of an old template file, for example `#FFCFB5.(response).body.$.id` or `{{global.limit.max}}`. Each
/// method reads a text 1 time: a text of the file can be very long.
final class OldReference {

	enum Found {

		NONE,

		/// The full text is 1 reference.
		ALONE,

		WITH_TEXT

	}

	private static final char COLOR_START = '#';

	private static final char BRACKET_OPEN = '[';

	private static final char BRACKET_CLOSE = ']';

	private static final String PATH_PUNCTUATION = "._-$:@*";

	private static final List<String> SIDES = List.of(".(response)", ".(request)");

	private static final String WRAPPER_START = "{%";

	private static final String WRAPPER_END = "%}";

	private static final String VARIABLE_START = "{{";

	private static final String VARIABLE_END = "}}";

	private static final String WEBHOOK_START = "${";

	private static final String WEBHOOK_END = "}";

	private OldReference() {
	}

	static Found foundIn(String text) {
		boolean holdsOne = holdsAColor(text) || holds(text, WRAPPER_START, WRAPPER_END)
				|| holds(text, VARIABLE_START, VARIABLE_END) || holds(text, WEBHOOK_START, WEBHOOK_END);
		if (!holdsOne) {
			return Found.NONE;
		}
		boolean alone = isColorReference(text) || isWrapped(text, WRAPPER_START, WRAPPER_END, OldReference::isColorReference)
				|| isWrapped(text, VARIABLE_START, VARIABLE_END, OldReference::isPath)
				|| isWrapped(text, WEBHOOK_START, WEBHOOK_END, OldReference::isPath);
		return alone ? Found.ALONE : Found.WITH_TEXT;
	}

	private static boolean holds(String text, String start, String end) {
		int open = text.indexOf(start);
		return open >= 0 && text.indexOf(end, open + start.length()) >= 0;
	}

	private static boolean holdsAColor(String text) {
		for (int i = text.indexOf(COLOR_START); i >= 0; i = text.indexOf(COLOR_START, i + 1)) {
			if (endOfTheSide(text, i) >= 0) {
				return true;
			}
		}
		return false;
	}

	/// The position after the color and the side of the reference that starts at `start`, or -1.
	private static int endOfTheSide(String text, int start) {
		int i = start + 1;
		while (i < text.length() && HexFormat.isHexDigit(text.charAt(i))) {
			i++;
		}
		if (i == start + 1) {
			return -1;
		}
		for (String side : SIDES) {
			if (text.startsWith(side, i)) {
				return i + side.length();
			}
		}
		return -1;
	}

	private static boolean isColorReference(String text) {
		int path = !text.isEmpty() && text.charAt(0) == COLOR_START ? endOfTheSide(text, 0) : -1;
		return path >= 0 && isPath(text.substring(path));
	}

	private static boolean isWrapped(String text, String start, String end, Predicate<String> inner) {
		return text.startsWith(start) && text.indexOf(end, start.length()) == text.length() - end.length()
				&& inner.test(text.substring(start.length(), text.length() - end.length()));
	}

	/// Outside brackets, a path has no space: a text around a reference can be a credential.
	private static boolean isPath(String text) {
		PathQuotes quotes = new PathQuotes();
		int open = 0;
		for (int i = 0; i < text.length(); i++) {
			char character = text.charAt(i);
			if (quotes.next(character)) {
				continue;
			}
			if (character == BRACKET_OPEN) {
				open++;
			}
			else if (character == BRACKET_CLOSE) {
				if (open == 0) {
					return false;
				}
				open--;
			}
			else if (open == 0 && !Character.isLetterOrDigit(character) && PATH_PUNCTUATION.indexOf(character) < 0) {
				return false;
			}
		}
		return open == 0;
	}

}
