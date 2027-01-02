package io.opencelium.core.monitoring;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** The database keeps the text: after a change of it, core cannot read a stored run record with the old one. */
public enum RunState {

	WAITING("waiting"),

	RUNNING("running"),

	COMPLETED("completed"),

	FAILED("failed"),

	STOPPED("stopped");

	private final String text;

	RunState(String text) {
		this.text = text;
	}

	public String text() {
		return text;
	}

	public boolean isEnd() {
		return switch (this) {
			case WAITING, RUNNING -> false;
			case COMPLETED, FAILED, STOPPED -> true;
		};
	}

	/**
	 * A run that waits can end without a start, also when only the write of its start failed. A run that is running can
	 * get this state again, because each write of its nodes has the state too.
	 */
	public List<RunState> before() {
		return switch (this) {
			case WAITING -> List.of();
			case RUNNING -> List.of(WAITING, RUNNING);
			case COMPLETED, FAILED, STOPPED -> List.of(WAITING, RUNNING);
		};
	}

	public static Optional<RunState> of(String text) {
		return Arrays.stream(values()).filter(state -> state.text.equals(text)).findFirst();
	}

}
