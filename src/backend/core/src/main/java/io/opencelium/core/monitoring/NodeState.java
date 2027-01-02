package io.opencelium.core.monitoring;

import java.util.Arrays;
import java.util.Optional;

/** The database keeps the text: after a change of it, core cannot read a stored run record with the old one. */
public enum NodeState {

	NOT_STARTED("not-started"),

	RUNNING("running"),

	DONE("done"),

	FAILED("failed"),

	STOPPED("stopped");

	private final String text;

	NodeState(String text) {
		this.text = text;
	}

	public String text() {
		return text;
	}

	public static Optional<NodeState> of(String text) {
		return Arrays.stream(values()).filter(state -> state.text.equals(text)).findFirst();
	}

}
