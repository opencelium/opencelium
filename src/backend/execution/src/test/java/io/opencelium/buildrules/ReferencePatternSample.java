package io.opencelium.buildrules;

import java.util.function.Function;
import java.util.regex.Pattern;

/** Breaks the rule for the regular expressions of the JDK: a static field holds the compiler, not an expression. */
class ReferencePatternSample {

	static final Function<String, Pattern> COMPILER = Pattern::compile;

}
