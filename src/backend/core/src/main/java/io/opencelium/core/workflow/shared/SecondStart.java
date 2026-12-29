package io.opencelium.core.workflow.shared;

import java.util.Optional;

public enum SecondStart {

	PARALLEL("parallel"),

	WAIT("wait"),

	SKIP("skip");

	/** The database and the API hold this text, so it must not change. */
	private final String text;

	SecondStart(String text) {
		this.text = text;
	}

	public static Optional<SecondStart> of(String text) {
		for (SecondStart secondStart : values()) {
			if (secondStart.text.equals(text)) {
				return Optional.of(secondStart);
			}
		}
		return Optional.empty();
	}

	/**
	 * Also {@code true} for {@link #SKIP}: runs from before this choice can still wait, and they must start one after
	 * the other.
	 */
	public boolean permitsOnlyOneOpenRun() {
		return switch (this) {
			case PARALLEL -> false;
			case WAIT, SKIP -> true;
		};
	}

	public boolean permitsOnlyOneRun() {
		return switch (this) {
			case PARALLEL, WAIT -> false;
			case SKIP -> true;
		};
	}

	public String text() {
		return text;
	}

}
