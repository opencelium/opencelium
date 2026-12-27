package io.opencelium.core.workflow.shared;

import java.util.Optional;

/**
 * The result of a second start: a start of a workflow that has an open run. The field {@code secondStart} of the settings
 * of a workflow holds its text.
 */
public enum SecondStart {

	/** The new run starts immediately. */
	PARALLEL("parallel"),

	/** The new run starts after the open run. */
	WAIT("wait"),

	/** The new run does not start. */
	SKIP("skip");

	private final String text;

	SecondStart(String text) {
		this.text = text;
	}

	/**
	 * @param text the text of the field {@code secondStart}, for example {@code skip}
	 * @return the result with the text; empty when none has it. Capital letters and small letters are different.
	 */
	public static Optional<SecondStart> of(String text) {
		for (SecondStart secondStart : values()) {
			if (secondStart.text.equals(text)) {
				return Optional.of(secondStart);
			}
		}
		return Optional.empty();
	}

	/**
	 * @return {@code true} when no run of the workflow can start during another one. With {@link #SKIP}, the runs that waited
	 *         already before this choice start one after the other.
	 */
	public boolean permitsOnlyOneOpenRun() {
		return switch (this) {
			case PARALLEL -> false;
			case WAIT, SKIP -> true;
		};
	}

	/**
	 * @return {@code true} when a start of the workflow gives no run while another one waits or is open
	 */
	public boolean permitsOnlyOneRun() {
		return switch (this) {
			case PARALLEL, WAIT -> false;
			case SKIP -> true;
		};
	}

	/** @return the text of the field: a fixed text, never the name of the constant */
	public String text() {
		return text;
	}

}
