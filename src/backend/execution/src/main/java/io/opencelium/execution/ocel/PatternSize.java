package io.opencelium.execution.ocel;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Counts the parts of 1 pattern after each repetition is written out, without the library that later reads the pattern.
 * A character, a character class and each of the signs {@code | * + ?} is 1 part, and a group is 2 parts, its start and
 * its end. Parts side by side add up, and a repetition multiplies the part before it: {@code (abc){2}} has the size 10.
 * <p>
 * The library writes out a repetition with the same signs, and they count too. After the smallest number, each part gets
 * a {@code ?}, so <code>a{2,5}</code> has 5 characters and 3 signs. A repetition without an end gets 1 sign:
 * <code>a{2,}</code> becomes {@code aa+}, and <code>a{0,}</code> becomes {@code a*}. A part that is repeated 0 times
 * counts 1 time: the library keeps an empty part for it, which a later repetition writes out.
 * <p>
 * A Unicode class such as {@code \pL} adds {@value #UNICODE_CLASS_PARTS} parts 1 time. The library makes a table with
 * hundreds of ranges for it, and all repetitions of the class share this table.
 * <p>
 * A range of a character class adds 1 part for each {@value #CHARACTERS_OF_A_RANGE_PART} characters in it, also 1 time.
 * After {@code (?i)}, the library goes through each character of a range, so a range of a few characters of text can need
 * as much time as thousands of parts. A range counts without {@code (?i)} too, which keeps the rule simple.
 * <p>
 * The library writes out each repetition, so a size that is too low lets an expensive pattern pass. Thus the counter
 * finds the parts of a pattern exactly as the library does. Braces in a character class or in a text between {@code \Q}
 * and {@code \E} are no repetition. A repetition after a change of the flags, for example after {@code (?i)}, or after an
 * empty {@code \Q\E} repeats the part before that. So <code>a{9}(?i){9}</code> has the size 81 without a group. For a
 * pattern that the library refuses, the size can be different, because the library then writes out nothing.
 * <p>
 * The counter goes through the pattern 1 time without recursion, so no pattern fills the stack of the thread.
 */
final class PatternSize {

	/** The start and the end of a group. The library writes them out too, also for a group without a content. */
	private static final int GROUP_PARTS = 2;

	/** The parts that the table of a Unicode class adds: it needs about as much memory as 50 characters written out. */
	private static final int UNICODE_CLASS_PARTS = 50;

	/** A smaller range, for example {@code a-z}, adds nothing. */
	private static final int CHARACTERS_OF_A_RANGE_PART = 100;

	/** Each larger size becomes this one, which is above each limit. The product of 2 counts is in the range of a long. */
	private static final long MAX_COUNT = 1_000_000;

	/** Each number with more digits is larger than the largest count. */
	private static final int MAX_COUNT_DIGITS = 7;

	/** A repetition with a number. Other braces are text, also braces around a number with a zero at its start. */
	private static final Pattern REPETITION = Pattern.compile("\\{(0|[1-9][0-9]*)(?:(,)(0|[1-9][0-9]*)?)?}");

	/** The start of a group with its name or its flags, for example {@code (}, {@code (?:} and {@code (?P<name>}. */
	private static final Pattern GROUP_START = Pattern.compile("\\((?:\\?(?:P?<[^>]*>|[A-Za-z-]*:))?");

	/** A change of the flags for the parts after it. */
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
	 * after it. The 2 groups are the first and the last character of a range.
	 */
	private static final Pattern PART_OF_A_CLASS = Pattern.compile(
			"\\[:.*?:]|" + CLASS_ESCAPE + "|(" + CHARACTER + ")(?:-(?!])(" + CHARACTER + "))?", Pattern.DOTALL);

	private static final Pattern UNICODE_CLASS = Pattern.compile("\\\\[pP]");

	private static final String TEXT_START = "\\Q";

	private static final String TEXT_END = "\\E";

	private final String pattern;

	/** The index of the first character that the counter has not read. */
	private int position;

	/** For each open group, the size before it in the group around it. */
	private final Deque<Long> beforeTheOpenGroups = new ArrayDeque<>();

	/** The size of the open group, without the last part. */
	private long beforeTheLastPart;

	/** The size of the last part, which a repetition after it multiplies. */
	private long inTheLastPart;

	private long unicodeClasses;

	/** The parts that the ranges of all character classes add. */
	private long partsOfRanges;

	private PatternSize(String pattern) {
		this.pattern = pattern;
	}

	/**
	 * @param pattern the text of a pattern, also a text that is not correct
	 * @return the number of parts, and 1,000,000 for each larger number
	 */
	static long of(String pattern) {
		return new PatternSize(pattern).count();
	}

	private long count() {
		while (hasMore()) {
			switch (pattern.charAt(position)) {
				case '(' -> flagsOrGroup();
				case ')' -> endOfGroup();
				case '{' -> repetitionOrText();
				case '*', '+', '?' -> signOfTheLastPart();
				case '\\' -> escape();
				case '[' -> characterClass();
				default -> partUpTo(position + 1);
			}
		}
		while (!beforeTheOpenGroups.isEmpty()) {
			endOfGroup();
		}
		return Math.min(inTheGroup() + unicodeClasses * UNICODE_CLASS_PARTS + partsOfRanges, MAX_COUNT);
	}

	/** Without a number, the library writes out the part before the sign 1 time, together with the sign. */
	private void signOfTheLastPart() {
		inTheLastPart++;
		position++;
	}

	private void flagsOrGroup() {
		Matcher flags = matcherOf(FLAGS);
		if (flags.lookingAt()) {
			position = flags.end();
			return;
		}
		beforeTheOpenGroups.push(inTheGroup());
		beforeTheLastPart = 0;
		inTheLastPart = 0;
		position = endOf(GROUP_START);
	}

	private void endOfGroup() {
		inTheLastPart = inTheGroup() + GROUP_PARTS;
		beforeTheLastPart = beforeTheOpenGroups.isEmpty() ? 0 : beforeTheOpenGroups.pop();
		position++;
	}

	private void repetitionOrText() {
		Matcher repetition = matcherOf(REPETITION);
		if (!repetition.lookingAt()) {
			partUpTo(position + 1);
			return;
		}
		long least = countOf(repetition.group(1));
		long most = least;
		long signs = 0;
		if (repetition.group(3) != null) {
			most = Math.max(least, countOf(repetition.group(3)));
			signs = most - least;
		}
		else if (repetition.group(2) != null) {
			signs = 1;
		}
		inTheLastPart = Math.min(inTheLastPart * Math.max(most, 1) + signs, MAX_COUNT);
		position = repetition.end();
	}

	/** In a text between {@code \Q} and {@code \E}, a repetition after it repeats only the last character. */
	private void escape() {
		if (!pattern.startsWith(TEXT_START, position)) {
			countAUnicodeClass();
			partUpTo(endOf(ESCAPE));
			return;
		}
		int start = position + TEXT_START.length();
		int end = pattern.indexOf(TEXT_END, start);
		int characters = (end < 0 ? pattern.length() : end) - start;
		if (characters > 0) {
			partUpTo(start + characters);
			beforeTheLastPart += characters - 1;
		}
		position = end < 0 ? pattern.length() : end + TEXT_END.length();
	}

	private void countAUnicodeClass() {
		if (matcherOf(UNICODE_CLASS).lookingAt()) {
			unicodeClasses++;
		}
	}

	/** A closing bracket directly after the start is a character of the class. */
	private void characterClass() {
		position++;
		if (isAt('^')) {
			position++;
		}
		do {
			countAUnicodeClass();
			partOfAClass();
		}
		while (hasMore() && !isAt(']'));
		partUpTo(position + 1);
	}

	private void partOfAClass() {
		Matcher part = matcherOf(PART_OF_A_CLASS);
		if (!part.lookingAt()) {
			return;
		}
		if (part.group(2) != null) {
			int characters = codePointOf(part.group(2)) - codePointOf(part.group(1)) + 1;
			partsOfRanges += Math.max(characters, 0) / CHARACTERS_OF_A_RANGE_PART;
		}
		position = part.end();
	}

	/** @param character 1 character, or its escape */
	private static int codePointOf(String character) {
		if (character.length() == 1 || character.charAt(0) != '\\') {
			return character.codePointAt(0);
		}
		return switch (character.charAt(1)) {
			case 'a' -> 0x07;
			case 't' -> '\t';
			case 'n' -> '\n';
			case 'v' -> 0x0B;
			case 'f' -> '\f';
			case 'r' -> '\r';
			case 'x' -> valueOf(character, 16);
			case '0', '1', '2', '3', '4', '5', '6', '7' -> valueOf(character, 8);
			default -> character.codePointAt(1);
		};
	}

	/** @return the number that the digits of the escape make, and the largest code point for each larger number */
	private static int valueOf(String escape, int radix) {
		int value = 0;
		for (int index = 1; index < escape.length(); index++) {
			int digit = Character.digit(escape.charAt(index), radix);
			if (digit >= 0) {
				value = Math.min(value * radix + digit, Character.MAX_CODE_POINT);
			}
		}
		return value;
	}

	/** Ends the last part and reads the next one, which has the size 1. */
	private void partUpTo(int end) {
		beforeTheLastPart = inTheGroup();
		inTheLastPart = 1;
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
