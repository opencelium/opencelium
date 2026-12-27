package io.opencelium.core.monitoring;

import java.util.Objects;

/**
 * A run that waits for its turn, for the rule that decides about the turn.
 *
 * @param run         the run ID
 * @param workflowKey the workflow key
 */
public record WaitingRun(String run, String workflowKey) {

	public WaitingRun {
		Objects.requireNonNull(run, "run");
		Objects.requireNonNull(workflowKey, "workflowKey");
	}

}
