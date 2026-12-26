package io.opencelium.core.monitoring;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The state of a run. It is also the only place with the permitted changes: each write of a state has the states of
 * {@link #before()} as its condition. A run with an end state never changes. This includes a run that is failed because of
 * the time, although the database keeps an earlier state. So the condition also has the latest start time for a run without
 * a turn, and {@link SignOfLife} for each other run.
 */
public enum RunState {

	/** The run did not start yet: it waits for its turn, or after its turn for the engine. */
	WAITING("waiting"),

	/** The engine executes the nodes of the run. */
	RUNNING("running"),

	/** The run ended after its last node. This is an end state. */
	COMPLETED("completed"),

	/** The run ended with an error, and core does not start it again. This is an end state. */
	FAILED("failed"),

	/** An OpenCelium user stopped the run, and core does not start it again. This is an end state. */
	STOPPED("stopped");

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

	/** @return {@code true} for a state that never changes, because the run ended */
	boolean isEnd() {
		return switch (this) {
			case WAITING, RUNNING -> false;
			case COMPLETED, FAILED, STOPPED -> true;
		};
	}

	/**
	 * A run that waits can end too. It is failed or stopped before its start, or its end is the first write that the
	 * database gets, because the write of its start failed. A run that is running can get this state again: each write of its
	 * nodes has the state too, and core repeats a write when it does not know if the database did it.
	 *
	 * @return the states that can change into this state
	 */
	List<RunState> before() {
		return switch (this) {
			case WAITING -> List.of();
			case RUNNING -> List.of(WAITING, RUNNING);
			case COMPLETED, FAILED, STOPPED -> List.of(WAITING, RUNNING);
		};
	}

	/**
	 * @param text the text of a state, as a stored run record gives it; the comparison is exact
	 * @return the state with the text; empty when no state has it
	 */
	static Optional<RunState> of(String text) {
		return Arrays.stream(values()).filter(state -> state.text.equals(text)).findFirst();
	}

}
