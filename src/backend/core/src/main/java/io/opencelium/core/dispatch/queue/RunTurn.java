package io.opencelium.core.dispatch.queue;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Component;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.core.dispatch.job.RunJob;
import io.opencelium.core.dispatch.job.RunJobs;
import io.opencelium.core.monitoring.RunAtItsTurn;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.execution.engine.shared.InternalErrors;

/**
 * The turn of 1 run: core examines the run, keeps the version of its workflow, and gives the job message to the transport.
 * A run that cannot start is failed. This is also the result of an unexpected error, because the start of the run already
 * has its response, and nobody else could show the error.
 * <p>
 * The application log has the class and the stack lines of an unexpected error, and never its text, which can hold a value
 * of the workflow or a credential.
 */
@Component
class RunTurn {

	private static final Log log = LogFactory.getLog(RunTurn.class);

	private static final RunError WORKFLOW_NOT_FOUND = new RunError("workflow-not-found",
			"Somebody deleted the workflow before the turn of the run.");

	private static final String INTERNAL_ERROR = "internal-error";

	private static final String INTERNAL_ERROR_MESSAGE = "Core has a defect, or its memory is not sufficient. Give the error"
			+ " ID to the operator of OpenCelium: the application log has the cause with this ID.";

	private final RunService runs;

	private final RunJobs jobs;

	private final JobMessageTransport transport;

	RunTurn(RunService runs, RunJobs jobs, JobMessageTransport transport) {
		this.runs = runs;
		this.jobs = jobs;
		this.transport = transport;
	}

	/**
	 * Gives the run its turn. The call does nothing when the run cannot get a turn. No failure comes out of the call.
	 *
	 * @param run the run ID of a run of the current tenant
	 */
	void give(String run) {
		Optional<RunAtItsTurn> atItsTurn;
		try {
			atItsTurn = runs.giveTurn(run);
		}
		catch (RuntimeException | Error failure) {
			log.error("The run " + run + " got no turn." + InternalErrors.linesOf(failure));
			return;
		}
		atItsTurn.ifPresent(this::startOrFail);
	}

	private void startOrFail(RunAtItsTurn atItsTurn) {
		String run = atItsTurn.run();
		try {
			switch (jobs.make(atItsTurn)) {
				case RunJob.Ready ready -> {
					// Before the transport, because the engine can report the end of the run at once.
					runs.keepWorkflow(run, ready.workflow());
					transport.send(ready.jobMessage());
				}
				case RunJob.Refused refused -> {
					runs.keepWorkflow(run, refused.workflow());
					runs.failAtTheTurn(run, refused.errors());
				}
				case RunJob.WithoutAWorkflow _ -> runs.failAtTheTurn(run, List.of(WORKFLOW_NOT_FOUND));
			}
		}
		catch (RuntimeException | Error failure) {
			failWithAnInternalError(run, failure);
		}
	}

	private void failWithAnInternalError(String run, Throwable cause) {
		String errorId = UUID.randomUUID().toString();
		log.error("The run " + run + " failed at its turn with the internal error " + errorId + "."
				+ InternalErrors.linesOf(cause));
		try {
			runs.failAtTheTurn(run, List.of(new RunError(INTERNAL_ERROR, INTERNAL_ERROR_MESSAGE, null, null, null, null,
					null, null, null, null, errorId, List.of())));
		}
		catch (RuntimeException | Error failure) {
			log.error("The run record of the run " + run + " did not get the internal error " + errorId + "."
					+ InternalErrors.linesOf(failure));
		}
	}

}
