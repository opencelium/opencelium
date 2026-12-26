package io.opencelium.core.dispatch.job;

import java.util.List;
import java.util.Objects;

import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.workflow.WorkflowRevision;

/** The result of the examination of a run at its turn. */
public sealed interface RunJob {

	/**
	 * The run can start.
	 *
	 * @param workflow   the version of the workflow that the run uses
	 * @param jobMessage the bytes for the engine; the record keeps this array and no copy, because it can have many megabytes
	 */
	record Ready(WorkflowRevision workflow, byte[] jobMessage) implements RunJob {

		public Ready {
			Objects.requireNonNull(workflow, "workflow");
			Objects.requireNonNull(jobMessage, "jobMessage");
		}

	}

	/**
	 * The run cannot start.
	 *
	 * @param workflow the version of the workflow that core examined
	 * @param errors   the reasons, at least 1
	 */
	record Refused(WorkflowRevision workflow, List<RunError> errors) implements RunJob {

		public Refused {
			Objects.requireNonNull(workflow, "workflow");
			errors = List.copyOf(errors);
			if (errors.isEmpty()) {
				throw new IllegalArgumentException("A run that cannot start has at least 1 error.");
			}
		}

	}

	/** The workflow does not exist any more, so the run does not start. */
	record WithoutAWorkflow() implements RunJob {

	}

}
