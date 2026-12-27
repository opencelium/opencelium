package io.opencelium.core.dispatch;

import io.opencelium.core.monitoring.RunView;

/** The result of a start of a workflow by an OpenCelium user with a sufficient access level, or without access. */
public sealed interface RunStartResult {

	/**
	 * The workflow has a new run, which waits for its turn.
	 *
	 * @param run the run record of the new run
	 */
	record Started(RunView run) implements RunStartResult {

	}

	/**
	 * No workflow of the current tenant has the workflow key, or the sender has no access to it. Nothing tells the caller
	 * which case it is, so that no response shows that the workflow exists. Core keeps no run record.
	 */
	record NotFound() implements RunStartResult {

	}

	/**
	 * The workflow has the choice {@code skip} for its second start, and another run of it waits or is open. Core keeps no run
	 * record.
	 */
	record Skipped() implements RunStartResult {

	}

	/**
	 * The run queue has no space for a run of the workflow. Core keeps no run record.
	 *
	 * @param setting the setting key of the limit that the waiting runs reached
	 * @param limit   the value of the setting, the most permitted waiting runs
	 */
	record QueueFull(String setting, int limit) implements RunStartResult {

	}

}
