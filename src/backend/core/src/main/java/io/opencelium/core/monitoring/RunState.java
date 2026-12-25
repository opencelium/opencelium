package io.opencelium.core.monitoring;

import java.util.Arrays;
import java.util.Optional;

/** The state of a run. */
public enum RunState {

	/** The run did not start yet, and its latest start time is later. */
	WAITING("waiting"),

	/** The run ended with an error, and core does not start it again. */
	FAILED("failed");

	private final String text;

	RunState(String text) {
		this.text = text;
	}

	/**
	 * @return the text of the state in a run record, in the database and in a response: a fixed text, never the name of the
	 *         constant
	 */
	public String text() {
		return text;
	}

	/**
	 * @param text the text of a state, as a stored run record gives it; the comparison is exact
	 * @return the state with the text; empty when no state has it
	 */
	static Optional<RunState> of(String text) {
		return Arrays.stream(values()).filter(state -> state.text.equals(text)).findFirst();
	}

}
