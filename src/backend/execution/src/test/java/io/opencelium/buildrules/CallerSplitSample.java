package io.opencelium.buildrules;

/** Breaks the rule for the regular expressions of the JDK: the split reads the separator as a regular expression. */
class CallerSplitSample {

	String[] split(String text, String separator) {
		return text.split(separator);
	}

}
