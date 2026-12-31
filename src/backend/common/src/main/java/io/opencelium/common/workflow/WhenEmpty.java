package io.opencelium.common.workflow;

import java.util.Optional;

public enum WhenEmpty {

	SKIP("skip"),

	SEND("send");

	/// The stored workflows have this text, so it must not change.
	private final String text;

	WhenEmpty(String text) {
		this.text = text;
	}

	public static Optional<WhenEmpty> of(String text) {
		for (WhenEmpty whenEmpty : values()) {
			if (whenEmpty.text.equals(text)) {
				return Optional.of(whenEmpty);
			}
		}
		return Optional.empty();
	}

}
