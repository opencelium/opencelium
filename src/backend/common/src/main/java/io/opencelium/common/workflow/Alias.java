package io.opencelium.common.workflow;

import java.util.Set;
import java.util.regex.Pattern;

public final class Alias {

	public static final int MAX_LENGTH = 100;

	public static final String GLOBAL = "global";

	public static final String WEBHOOK = "webhook";

	/**
	 * No reference can start with it yet. It is reserved, so that a later reference to the data of a run is never the
	 * alias of a node in a stored workflow.
	 */
	public static final String RUN = "run";

	private static final Set<String> RESERVED = Set.of(GLOBAL, WEBHOOK, RUN);

	/**
	 * An alias is a part of a JSON Pointer and of a field path of the database, and nothing escapes it there: with a
	 * dot or a slash, an alias would name another place.
	 */
	private static final Pattern ID_FORM = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0," + (MAX_LENGTH - 1) + "}");

	private Alias() {
	}

	public static boolean isAlias(String text) {
		return hasIdForm(text) && !RESERVED.contains(text);
	}

	public static boolean hasIdForm(String text) {
		return ID_FORM.matcher(text).matches();
	}

}
