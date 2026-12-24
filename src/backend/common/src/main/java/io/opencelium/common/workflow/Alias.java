package io.opencelium.common.workflow;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * The form of the alias of a node: an ASCII letter first, and then ASCII letters, digits, {@code _} and {@code -},
 * {@value #MAX_LENGTH} characters or less. It is the form of an ID of an invoker. A reference to a node starts with its
 * alias, so the 2 words that start a reference to other data are no alias. The word {@value #RUN} is no alias either.
 */
public final class Alias {

	/** The largest number of characters of an alias. */
	public static final int MAX_LENGTH = 100;

	/** The first word of a reference to a Global Param. */
	public static final String GLOBAL = "global";

	/** The first word of a reference to the start data of a workflow. */
	public static final String WEBHOOK = "webhook";

	/**
	 * A word that no reference can start with: no data has it. It is reserved so that a later reference to the data of a
	 * run does not collide with the alias of a node in a stored workflow.
	 */
	public static final String RUN = "run";

	private static final Set<String> RESERVED = Set.of(GLOBAL, WEBHOOK, RUN);

	private static final Pattern ID_FORM = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0," + (MAX_LENGTH - 1) + "}");

	private Alias() {
	}

	/** @return {@code true} when a node can have the text as its alias */
	public static boolean isAlias(String text) {
		return hasIdForm(text) && !RESERVED.contains(text);
	}

	/**
	 * @return {@code true} when the text has the form of an ID, also for a reserved word: the name of a Global Param has
	 *         this form too, and a reserved word is a correct name
	 */
	public static boolean hasIdForm(String text) {
		return ID_FORM.matcher(text).matches();
	}

}
