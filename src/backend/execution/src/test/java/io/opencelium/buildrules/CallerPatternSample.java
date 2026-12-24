package io.opencelium.buildrules;

import java.util.regex.Pattern;

/** Breaks the rule for the regular expressions of the JDK: the expression is a text of the caller. */
class CallerPatternSample {

	boolean matches(String expression, String text) {
		return Pattern.compile(expression).matcher(text).matches();
	}

}
