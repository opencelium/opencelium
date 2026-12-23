package io.opencelium.execution.ocel;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Counts the repetitions of 1 pattern without the library that later reads it. Numbers side by side add up, and a
 * repeated group multiplies the numbers in it: <code>(a{2}b{3}){4}</code> has 20 repetitions. The number of a repetition
 * is its largest one, for example 5 in <code>a{2,5}</code>. A repetition without an end has its smallest number, or 1 for
 * <code>a{0,}</code>. A part that is repeated 0 times gives 0, because the library drops it.
 * <p>
 * The library writes out each repetition, so a count that is too low lets an expensive pattern pass. Thus the counter
 * finds the parts of a pattern exactly as the library does. Braces in a character class or in a text between {@code \Q}
 * and {@code \E} are no repetition. A repetition after a change of the flags, for example after {@code (?i)}, or after an
 * empty {@code \Q\E} repeats the part before that. So <code>a{9}(?i){9}</code> has 81 repetitions without a group. For a
 * pattern that the library refuses, the count can be different, because the library then writes out nothing.
 * <p>
 * The counter goes through the pattern 1 time without recursion, so no pattern fills the stack of the thread.
 */
final class PatternRepetitions {

	/** Each larger count becomes this one, which is above each limit. The product of 2 counts is in the range of a long. */
	private static final long MAX_COUNT = 1_000_000;

	/** Each number with more digits is larger than the largest count. */
	private static final int MAX_COUNT_DIGITS = 7;

	/** A repetition with a number. Other braces are text, also braces around a number with a zero at its start. */
	private static final Pattern REPETITION = Pattern.compile("\\{(0|[1-9][0-9]*)(?:(,)(0|[1-9][0-9]*)?)?}");

	/** A change of the flags for the parts after it. Together with a colon, the flags start a group. */
	private static final Pattern FLAGS = Pattern.compile("\\(\\?[A-Za-z-]*\\)");

	/** An escape that stands for a class of characters, for example {@code \d}, {@code \pL} and <code>\p{Greek}</code>. */
	private static final String CLASS_ESCAPE = "\\\\(?:[dDsSwW]|[pP]\\{[^}]*}|[pP].)";

	/** 1 character, also as an escape, for example {@code \x41}, <code>\x{41}</code>, {@code \101} and {@code \]}. */
	private static final String CHARACTER = "(?:\\\\(?:x\\{[^}]*}|x..|[0-7]{1,3}|.)|.)";

	/** An escape outside a class, or 1 other character. */
	private static final Pattern ESCAPE = Pattern.compile(CLASS_ESCAPE + "|" + CHARACTER, Pattern.DOTALL);

	/**
	 * A part of a character class: a named class such as {@code [:alpha:]}, a class as an escape, a range or 1 character.
	 * Only a character can start a range. An opening bracket at the end of a range is a character, also when a colon is
	 * after it.
	 */
	private static final Pattern PART_OF_A_CLASS = Pattern.compile(
			"\\[:.*?:]|" + CLASS_ESCAPE + "|" + CHARACTER + "(?:-(?!])" + CHARACTER + ")?", Pattern.DOTALL);

	private static final String TEXT_START = "\\Q";

	private static final String TEXT_END = "\\E";

	private final String pattern;

	/** The index of the first character that the counter has not read. */
	private int position;

	/** For each open group, the repetitions before it in the group around it. */
	private final Deque<Long> beforeTheOpenGroups = new ArrayDeque<>();

	/** The repetitions in the open group, without the last part. */
	private long beforeTheLastPart;

	/** The repetitions in the last part, which a repetition after it multiplies. */
	private long inTheLastPart;

	private PatternRepetitions(String pattern) {
		this.pattern = pattern;
	}

	/**
	 * @param pattern the text of a pattern, also a text that is not correct
	 * @return the number of repetitions, and 1,000,000 for each larger number
	 */
	static long in(String pattern) {
		return new PatternRepetitions(pattern).count();
	}

	private long count() {
		while (hasMore()) {
			switch (pattern.charAt(position)) {
				case '(' -> flagsOrGroup();
				case ')' -> endOfGroup();
				case '{' -> repetitionOrText();
				// Without a number, the library writes out the part before it 1 time.
				case '*', '+', '?' -> position++;
				case '\\' -> escape();
				case '[' -> characterClass();
				default -> partUpTo(position + 1);
			}
		}
		while (!beforeTheOpenGroups.isEmpty()) {
			endOfGroup();
		}
		return inTheGroup();
	}

	private void flagsOrGroup() {
		Matcher flags = matcherOf(FLAGS);
		if (flags.lookingAt()) {
			position = flags.end();
			return;
		}
		// The other characters at the start of a group, for example a name, count as parts without a repetition.
		beforeTheOpenGroups.push(inTheGroup());
		beforeTheLastPart = 0;
		inTheLastPart = 0;
		position++;
	}

	private void endOfGroup() {
		inTheLastPart = inTheGroup();
		beforeTheLastPart = beforeTheOpenGroups.isEmpty() ? 0 : beforeTheOpenGroups.pop();
		position++;
	}

	private void repetitionOrText() {
		Matcher repetition = matcherOf(REPETITION);
		if (!repetition.lookingAt()) {
			partUpTo(position + 1);
			return;
		}
		long times = countOf(repetition.group(1));
		if (repetition.group(3) != null) {
			times = Math.max(times, countOf(repetition.group(3)));
		}
		else if (repetition.group(2) != null) {
			times = Math.max(times, 1);
		}
		inTheLastPart = Math.min(Math.max(inTheLastPart, 1) * times, MAX_COUNT);
		position = repetition.end();
	}

	/** In a text between {@code \Q} and {@code \E}, a repetition after it repeats only the last character. */
	private void escape() {
		if (!pattern.startsWith(TEXT_START, position)) {
			partUpTo(endOf(ESCAPE));
			return;
		}
		int start = position + TEXT_START.length();
		int end = pattern.indexOf(TEXT_END, start);
		if (end < 0) {
			partUpTo(pattern.length());
		}
		else if (end == start) {
			position = end + TEXT_END.length();
		}
		else {
			partUpTo(end + TEXT_END.length());
		}
	}

	/** A closing bracket directly after the start is a character of the class. */
	private void characterClass() {
		position++;
		if (isAt('^')) {
			position++;
		}
		do {
			position = endOf(PART_OF_A_CLASS);
		}
		while (hasMore() && !isAt(']'));
		partUpTo(position + 1);
	}

	/** Ends the last part and reads the next one, which has no repetition. */
	private void partUpTo(int end) {
		beforeTheLastPart = inTheGroup();
		inTheLastPart = 0;
		position = end;
	}

	private long inTheGroup() {
		return Math.min(beforeTheLastPart + inTheLastPart, MAX_COUNT);
	}

	/** @return the index after the text of the form at the position; the position when no such text is there */
	private int endOf(Pattern form) {
		Matcher text = matcherOf(form);
		return text.lookingAt() ? text.end() : position;
	}

	private Matcher matcherOf(Pattern form) {
		return form.matcher(pattern).region(position, pattern.length());
	}

	private boolean hasMore() {
		return position < pattern.length();
	}

	private boolean isAt(char character) {
		return hasMore() && pattern.charAt(position) == character;
	}

	private static long countOf(String digits) {
		return digits.length() > MAX_COUNT_DIGITS ? MAX_COUNT : Math.min(Long.parseLong(digits), MAX_COUNT);
	}

}
