package io.opencelium.core.dispatch;

import io.opencelium.core.monitoring.RunView;

/** The result of a stop of a run by an OpenCelium user with a sufficient access level, or without access. */
public sealed interface RunStopResult {

	/**
	 * The run has a stop, from this request or from an earlier one. A run without a turn is stopped, and for each other run,
	 * the transport got the stop.
	 *
	 * @param run the run record with the first stop. A run that had its turn can still wait or be open.
	 */
	record Accepted(RunView run) implements RunStopResult {

	}

	/**
	 * No run of the current tenant has the run ID, the sender has no access to its workflow, or the workflow is deleted.
	 * Nothing tells the caller which case it is, so that no response shows that the run exists.
	 */
	record NotFound() implements RunStopResult {

	}

	/** The run ended before the stop, also at its latest start time. Nothing changed. */
	record Ended() implements RunStopResult {

	}

}
