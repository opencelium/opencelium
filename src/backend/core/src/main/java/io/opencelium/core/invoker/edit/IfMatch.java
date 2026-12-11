package io.opencelium.core.invoker.edit;

/**
 * The header {@code If-Match} of a change, as the revision number that the HTTP client read. The comparison is strong:
 * only an entity tag without the prefix {@code W/} whose text is the written form of a revision number, for example
 * {@code "8"}, names a revision number.
 */
sealed interface IfMatch {

	/**
	 * @param header the value of the header {@code If-Match}; {@code null} when the request has no such header
	 * @return the revision number of the header, or the reason why the header names none
	 */
	static IfMatch of(String header) {
		throw new UnsupportedOperationException("The read of the header If-Match is not implemented yet.");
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
