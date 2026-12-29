package io.opencelium.execution.request;

public final class ItemLimitException extends IllegalArgumentException {

	private static final long serialVersionUID = 1L;

	public enum Limit {

		CHARACTERS,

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

	public Limit limit() {
		return limit;
	}

}
