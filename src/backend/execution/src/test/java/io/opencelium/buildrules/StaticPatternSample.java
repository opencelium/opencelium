package io.opencelium.buildrules;

import java.util.regex.Pattern;

/** Obeys the rule for the regular expressions of the JDK: the expression is fixed, and the replace reads a text. */
class StaticPatternSample {

	private static final Pattern DIGITS = Pattern.compile("[0-9]+");

	String replaceInDigits(String text, String old, String replacement) {
		return DIGITS.matcher(text).matches() ? text.replace(old, replacement) : text;
	}

}
