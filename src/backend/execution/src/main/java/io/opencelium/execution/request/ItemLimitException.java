package io.opencelium.execution.request;

/**
 * The values of the items of a connector go above a limit of {@link ItemValues}, or the URL of a node is too long with
 * them, so a request cannot have them. The message names no item and no part of a value.
 */
public final class ItemLimitException extends IllegalArgumentException {

	private static final long serialVersionUID = 1L;

	/** The limits of the values of the items in 1 request. */
	public enum Limit {

		/**
		 * {@value RequestLimits#MAX_CHARACTERS} characters for the values of all placeholders together, or the smaller
		 * number of a connector test, and {@value RequestLimits#MAX_CHARACTERS} characters for the encoded path and query of
		 * the URL of a node.
		 */
		CHARACTERS,

		/** {@value ItemValues#MAX_SEQUENCE_LENGTH} computed items in a sequence in which each one names the next one. */
		SEQUENCE

	}

	private final Limit limit;

	ItemLimitException(Limit limit) {
		super(switch (limit) {
			case CHARACTERS -> "The values of a request have more characters than their limit.";
			case SEQUENCE -> "A sequence of computed items, in which each item names the next one, has more than "
					+ ItemValues.MAX_SEQUENCE_LENGTH + " items.";
		});
		this.limit = limit;
	}

	/** @return the limit that the values are above */
	public Limit limit() {
		return limit;
	}

}
