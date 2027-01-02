package io.opencelium.core.workflow.legacy;

import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.execution.path.InvokerPath;

/// The path after the `$` of an old reference, for example `.result[i].id`, as the path of a reference of a workflow.
final class OldPath {

	/// Beside letters and digits, a name of an old path can have these characters.
	static final String NAME_PUNCTUATION = "_-$:@";

	/// After a selector, it reads the name of a field or the part of a text instead of a value.
	static final char NAME_MARK = '~';

	/// A name with another character of {@link #NAME_PUNCTUATION} has quotes in a path of a workflow.
	private static final String PLAIN_PUNCTUATION = "_-";

	private static final char POINT = '.';

	private static final char OPEN_BRACKET = '[';

	private static final char CLOSE_BRACKET = ']';

	private static final String EACH_ELEMENT = "*";

	private static final char QUOTE = '\'';

	private OldPath() {
	}

	/// Null when a step of the path has no rule, or when the path gets much too long. The exact limit is that of a save.
	/// `indexOfALetter` gives the selector for the letter of a LOOP, or null.
	static @Nullable String converted(String path, Function<String, @Nullable String> indexOfALetter) {
		StringBuilder converted = new StringBuilder();
		// A save counts the index of a LOOP as a number with 1 digit.
		int notCounted = 0;
		int i = 0;
		// Checked after each step: a path of the file can become many times as long.
		while (i < path.length() && converted.length() - notCounted <= InvokerPath.MAX_LENGTH) {
			char character = path.charAt(i);
			if (character == OPEN_BRACKET) {
				int close = path.indexOf(CLOSE_BRACKET, i);
				String selector = close < 0 ? null : selectorOf(path.substring(i + 1, close), indexOfALetter);
				if (selector == null) {
					return null;
				}
				converted.append(OPEN_BRACKET).append(selector).append(CLOSE_BRACKET);
				if (selector.startsWith(WorkflowRules.REFERENCE_START)) {
					notCounted += selector.length() - 1;
				}
				i = close + 1;
			}
			else if (character != POINT) {
				return null;
			}
			// A selector has no point before it in a path of a workflow.
			else if (i + 1 < path.length() && path.charAt(i + 1) == OPEN_BRACKET) {
				i++;
			}
			else {
				int end = endOfName(path, i + 1);
				if (end == i + 1) {
					return null;
				}
				append(converted, path.substring(i + 1, end));
				i = end;
			}
		}
		return converted.length() - notCounted <= InvokerPath.MAX_LENGTH ? converted.toString() : null;
	}

	/// The next selector from `from` on that reads the element of a LOOP with `forin` or `SplitString`: `['k']`,
	/// `['k']~` or `[k]~`. Null without one.
	static @Nullable ElementSelector nextElementSelector(String path, int from) {
		int open = path.indexOf(OPEN_BRACKET, from);
		while (open >= 0) {
			int close = path.indexOf(CLOSE_BRACKET, open);
			if (close < 0) {
				return null;
			}
			boolean quoted = close - open > 2 && path.charAt(open + 1) == QUOTE && path.charAt(close - 1) == QUOTE;
			boolean marked = close + 1 < path.length() && path.charAt(close + 1) == NAME_MARK;
			if (quoted || marked) {
				String letter = quoted ? path.substring(open + 2, close - 1) : path.substring(open + 1, close);
				return new ElementSelector(open, marked ? close + 2 : close + 1, letter, quoted, marked);
			}
			// Not from `open + 1`: many `[` before 1 `]` would take too long.
			open = path.indexOf(OPEN_BRACKET, close + 1);
		}
		return null;
	}

	static boolean isNumber(String text) {
		return !text.isEmpty() && text.chars().allMatch(digit -> digit >= '0' && digit <= '9');
	}

	static boolean isEachElement(String selector) {
		return selector.isEmpty() || EACH_ELEMENT.equals(selector);
	}

	private static @Nullable String selectorOf(String selector, Function<String, @Nullable String> indexOfALetter) {
		if (isEachElement(selector)) {
			return EACH_ELEMENT;
		}
		return isNumber(selector) ? selector : indexOfALetter.apply(selector);
	}

	private static int endOfName(String path, int start) {
		int end = start;
		while (end < path.length()
				&& (Character.isLetterOrDigit(path.charAt(end)) || NAME_PUNCTUATION.indexOf(path.charAt(end)) >= 0)) {
			end++;
		}
		return end;
	}

	private static void append(StringBuilder path, String name) {
		boolean plain = name.chars()
			.allMatch(character -> Character.isLetterOrDigit(character) || PLAIN_PUNCTUATION.indexOf(character) >= 0);
		path.append(plain ? POINT + name : "['" + name + "']");
	}

	/// `start` and `end` are the positions of the selector in its path, with its mark.
	record ElementSelector(int start, int end, String letter, boolean quoted, boolean marked) {

		/// Without the letter, which is a text of the file.
		@Override
		public String toString() {
			return "ElementSelector[quoted=" + quoted + ", marked=" + marked + "]";
		}

	}

}
