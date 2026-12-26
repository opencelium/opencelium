package io.opencelium.core.monitoring;

import java.util.Arrays;
import java.util.Optional;

/** The state of a node in a run. */
public enum NodeState {

	/** The run did not start the node. */
	NOT_STARTED("not-started"),

	/** The node started, and it has no result yet. */
	RUNNING("running"),

	/** The node has its result. */
	DONE("done"),

	/** The node has an error. */
	FAILED("failed"),

	/** The stop of the run ended the node before its result. */
	STOPPED("stopped");

	private final String text;

	NodeState(String text) {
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
	static Optional<NodeState> of(String text) {
		return Arrays.stream(values()).filter(state -> state.text.equals(text)).findFirst();
	}

}
