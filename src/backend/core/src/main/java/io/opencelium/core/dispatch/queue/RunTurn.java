package io.opencelium.core.dispatch.queue;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.core.dispatch.job.RunJobs;
import io.opencelium.core.monitoring.RunService;

/**
 * The turn of 1 run: core examines the run, keeps the version of its workflow, and gives the job message to the transport.
 * A run that cannot start is failed. This is also the result of an unexpected error, because the start of the run already
 * has its response, and nobody else could show the error.
 */
class RunTurn {

	private final RunService runs;

	private final RunJobs jobs;

	private final JobMessageTransport transport;

	RunTurn(RunService runs, RunJobs jobs, JobMessageTransport transport) {
		this.runs = runs;
		this.jobs = jobs;
		this.transport = transport;
	}

	/**
	 * Gives the run its turn. The call does nothing when the run cannot get a turn.
	 *
	 * @param run the run ID of a run of the current tenant
	 */
	void give(String run) {
		throw new UnsupportedOperationException("give");
	}

}
