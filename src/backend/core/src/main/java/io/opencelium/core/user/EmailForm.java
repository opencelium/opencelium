package io.opencelium.core.user;

public final class EmailForm {

	private EmailForm() {
	}

	public static boolean hasForm(String email) {
		int at = email.indexOf('@');
		return at > 0 && at < email.length() - 1 && email.indexOf('@', at + 1) < 0 && email.codePoints()
			.noneMatch(codePoint -> isWhitespace(codePoint) || Character.isISOControl(codePoint));
	}

	/** {@code Character.isWhitespace} is {@code false} for a no-break space. */
	private static boolean isWhitespace(int codePoint) {
		return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
	}

}
