package io.opencelium.core.dispatch.job;

import java.util.List;
import java.util.Objects;

import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.workflow.WorkflowRevision;

public sealed interface RunJob {

	/** Keeps the array itself and no copy, because it can have many megabytes. */
	record Ready(WorkflowRevision workflow, byte[] jobMessage) implements RunJob {

		public Ready {
			Objects.requireNonNull(workflow, "workflow");
			Objects.requireNonNull(jobMessage, "jobMessage");
		}

	}

	record Refused(WorkflowRevision workflow, List<RunError> errors) implements RunJob {

		public Refused {
			Objects.requireNonNull(workflow, "workflow");
			errors = List.copyOf(errors);
			if (errors.isEmpty()) {
				throw new IllegalArgumentException("A run that cannot start has at least 1 error.");
			}
		}

	}

	record WithoutAWorkflow() implements RunJob {

	}

}
