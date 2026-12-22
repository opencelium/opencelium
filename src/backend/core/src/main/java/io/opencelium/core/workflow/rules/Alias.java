package io.opencelium.core.workflow.rules;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * The form of the alias of a node: an ASCII letter first, and then ASCII letters, digits, {@code _} and {@code -},
 * {@value #MAX_LENGTH} characters or less. It is the form of an ID of an invoker. A reference to a node starts with its
 * alias, so the 2 words that start a reference to other data are no alias.
 */
final class Alias {

	static final int MAX_LENGTH = 100;

	/** The first word of a reference to a Global Param. */
	static final String GLOBAL = "global";

	/** The first word of a reference to the start data of a workflow. */
	static final String WEBHOOK = "webhook";

	private static final Set<String> RESERVED = Set.of(GLOBAL, WEBHOOK);

	private static final Pattern FORM = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0," + (MAX_LENGTH - 1) + "}");

	private Alias() {
	}

	/** @return {@code true} when a node can have the text as its alias */
	static boolean isAlias(String text) {
		return FORM.matcher(text).matches() && !RESERVED.contains(text);
	}

}
