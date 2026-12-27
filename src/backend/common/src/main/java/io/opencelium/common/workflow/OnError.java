package io.opencelium.common.workflow;

import java.util.Optional;

/**
 * What a failed request of a node does to the run. The field {@code onError} of a node that sends a request holds the text,
 * and a node without the field has {@link #STOP}.
 */
public enum OnError {

	/** The run fails, and no new node starts. */
	STOP("stop"),

	/** The node is failed, and the next entry of the order starts. */
	CONTINUE("continue");

	private final String text;

	OnError(String text) {
		this.text = text;
	}

	/**
	 * @param text the text of the field {@code onError} of a node, for example {@code continue}
	 * @return the value with the text; empty when no value has it
	 */
	public static Optional<OnError> of(String text) {
		for (OnError onError : values()) {
			if (onError.text.equals(text)) {
				return Optional.of(onError);
			}
		}
		return Optional.empty();
	}

}
