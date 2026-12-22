package io.opencelium.core.config;

/**
 * The header {@code If-Match} of a change, as the revision number that the HTTP client read. The comparison is strong:
 * only an entity tag without the prefix {@code W/} whose text is the written form of a revision number, for example
 * {@code "8"}, names a revision number.
 */
public sealed interface IfMatch {

	/**
	 * @param header the value of the header {@code If-Match}; {@code null} when the request has no such header. A request
	 *               with 2 such headers gives 1 text with both, which names no revision number.
	 * @return the revision number of the header, or the reason why the header names none
	 */
	static IfMatch of(String header) {
		if (header == null || header.equals("*")) {
			return new Missing();
		}
		boolean quoted = header.length() > 2 && header.startsWith("\"") && header.endsWith("\"");
		String text = quoted ? header.substring(1, header.length() - 1) : "";
		return isWrittenRevision(text) ? revision(text) : new NoRevision();
	}

	/**
	 * A revision number is written without a sign, without a 0 at the start, and with the digits 0 to 9 only, as the
	 * header {@code ETag} writes it. {@code Long.parseLong} reads more forms, so it cannot give this test.
	 */
	private static boolean isWrittenRevision(String text) {
		return !text.isEmpty() && text.charAt(0) != '0' && text.chars().allMatch(digit -> digit >= '0' && digit <= '9');
	}

	/** @return the revision number; no revision for a number that no revision number can be, as it has too many digits */
	private static IfMatch revision(String text) {
		try {
			return new Revision(Long.parseLong(text));
		}
		catch (NumberFormatException tooLarge) {
			return new NoRevision();
		}
	}

	/** The request has no header {@code If-Match}, or the header is {@code *}: the change gives no revision number. */
	record Missing() implements IfMatch {

	}

	/**
	 * The header is the strong entity tag of a revision number.
	 *
	 * @param number the revision number that the HTTP client read
	 */
	record Revision(long number) implements IfMatch {

	}

	/** The header is an entity tag that no revision number has, for example a weak entity tag. */
	record NoRevision() implements IfMatch {

	}

}
