package io.opencelium.core.dispatch.job;

import io.opencelium.core.monitoring.RunAtItsTurn;

/**
 * Examines a run at its turn and makes its job message. It reads the last saved version of the workflow, does the checks
 * with the sender and with the owner of the workflow, and gathers the data. This is the only class of this part that the
 * queue uses.
 */
public class RunJobs {

	/**
	 * @param run a run that got its turn
	 * @return the job message, or why the run does not start
	 */
	public RunJob make(RunAtItsTurn run) {
		throw new UnsupportedOperationException("make");
	}

}
