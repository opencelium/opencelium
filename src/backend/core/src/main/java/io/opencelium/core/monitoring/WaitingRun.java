package io.opencelium.core.monitoring;

import java.util.Objects;

public record WaitingRun(String run, String workflowKey) {

	public WaitingRun {
		Objects.requireNonNull(run, "run");
		Objects.requireNonNull(workflowKey, "workflowKey");
	}

}
