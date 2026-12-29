package io.opencelium.common.workflow;

import java.util.Optional;

public enum OnError {

	STOP("stop"),

	CONTINUE("continue");

	/** The stored workflows have this text, so it must not change. */
	private final String text;

	OnError(String text) {
		this.text = text;
	}

	public static Optional<OnError> of(String text) {
		for (OnError onError : values()) {
			if (onError.text.equals(text)) {
				return Optional.of(onError);
			}
		}
		return Optional.empty();
	}

}
