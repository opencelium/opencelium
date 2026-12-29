package io.opencelium.execution.ocel;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Must find the parts exactly as the library does: a size that is too low lets an expensive pattern pass. */
final class PatternSize {

	private static final int GROUP_PARTS = 2;

	/** The library makes 1 table for all repetitions of such a class, with the memory of about 50 characters. */
	private static final int UNICODE_CLASS_PARTS = 50;

	/** After {@code (?i)}, the library goes through each character of a range, so a short range can need much time. */
	private static final int CHARACTERS_OF_A_RANGE_PART = 100;

	/** Above each limit, and the product of 2 such counts is still in the range of a {@code long}. */
	private static final long MAX_COUNT = 1_000_000;

	private static final int MAX_COUNT_DIGITS = 7;

	private static final Pattern REPETITION = Pattern.compile("\\{(0|[1-9][0-9]*)(?:(,)(0|[1-9][0-9]*)?)?}");

	private static final Pattern GROUP_START = Pattern.compile("\\((?:\\?(?:P?<[^>]*>|[A-Za-z-]*:))?");

	private static final Pattern FLAGS = Pattern.compile("\\(\\?[A-Za-z-]*\\)");

	private static final String CLASS_ESCAPE = "\\\\(?:[dDsSwW]|[pP]\\{[^}]*}|[pP].)";

	private static final String CHARACTER = "(?:\\\\(?:x\\{[^}]*}|x..|[0-7]{1,3}|.)|.)";

	private static final Pattern ESCAPE = Pattern.compile(CLASS_ESCAPE + "|" + CHARACTER, Pattern.DOTALL);

	private static final Pattern PART_OF_A_CLASS = Pattern.compile(
			"\\[:.*?:]|" + CLASS_ESCAPE + "|(" + CHARACTER + ")(?:-(?!])(" + CHARACTER + "))?", Pattern.DOTALL);

	private static final Pattern UNICODE_CLASS = Pattern.compile("\\\\[pP]");

	private static final String TEXT_START = "\\Q";

	private static final String TEXT_END = "\\E";

	private final String pattern;

	private int position;

	/** In place of a recursion, because a pattern can have thousands of open groups. */
	private final Deque<Long> beforeTheOpenGroups = new ArrayDeque<>();

	private long beforeTheLastPart;

	private long inTheLastPart;

	private long unicodeClasses;

	private long partsOfRanges;

	private PatternSize(String pattern) {
		this.pattern = pattern;
	}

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

	private void signOfTheLastPart() {
		inTheLastPart++;
		position++;
	}

	private void flagsOrGroup() {
		Matcher flags = matcherOf(FLAGS);
		// The last part stays, because the library repeats it also after a change of the flags: a{9}(?i){9} has the
		// size 81.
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
		// The library keeps an empty part for 0 repetitions, and a later repetition writes it out, so it counts 1 time.
		inTheLastPart = Math.min(inTheLastPart * Math.max(most, 1) + signs, MAX_COUNT);
		position = repetition.end();
	}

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

	private void partUpTo(int end) {
		beforeTheLastPart = inTheGroup();
		inTheLastPart = 1;
		position = end;
	}

	private long inTheGroup() {
		return Math.min(beforeTheLastPart + inTheLastPart, MAX_COUNT);
	}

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
