package io.opencelium.core.user;

/**
 * The form of the email of an OpenCelium user: 1 character {@code @} with at least 1 character before it and 1 after
 * it, and no whitespace and no control character. A no-break space counts as whitespace. The rule does not examine
 * more: only a message to the address shows that it exists. The admin who makes or changes an OpenCelium user and the
 * OpenCelium user who changes its own email follow this 1 rule.
 */
public final class EmailForm {

	private EmailForm() {
	}

	/**
	 * @param email the text to examine
	 * @return whether the text has the form of an email
	 * @throws NullPointerException when there is no text
	 */
	public static boolean hasForm(String email) {
		int at = email.indexOf('@');
		return at > 0 && at < email.length() - 1 && email.indexOf('@', at + 1) < 0 && email.codePoints()
			.noneMatch(codePoint -> isWhitespace(codePoint) || Character.isISOControl(codePoint));
	}

	/** Whether the code point is whitespace: each space separator counts, also the no-break spaces. */
	private static boolean isWhitespace(int codePoint) {
		return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
	}

}
