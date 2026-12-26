package io.opencelium.core.dispatch.job;

import java.util.List;

import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.workflow.WorkflowRevision;

/** The result of the examination of a run at its turn. */
public sealed interface RunJob {

	/**
	 * The run can start.
	 *
	 * @param workflow   the version of the workflow that the run uses
	 * @param jobMessage the bytes for the engine
	 */
	record Ready(WorkflowRevision workflow, byte[] jobMessage) implements RunJob {

	}

	/**
	 * The run cannot start.
	 *
	 * @param workflow the version of the workflow that core examined
	 * @param errors   the reasons, at least 1
	 */
	record Refused(WorkflowRevision workflow, List<RunError> errors) implements RunJob {

	}

	/** The workflow does not exist any more, so the run does not start. */
	record WithoutAWorkflow() implements RunJob {

	}

}
