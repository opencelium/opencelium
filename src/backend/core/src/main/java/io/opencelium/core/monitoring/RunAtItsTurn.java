package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Objects;

public record RunAtItsTurn(String run, String workflowKey, String senderId, StartedBy startedBy, Instant startBefore) {

	public RunAtItsTurn {
		Objects.requireNonNull(run, "run");
		Objects.requireNonNull(workflowKey, "workflowKey");
		Objects.requireNonNull(senderId, "senderId");
		Objects.requireNonNull(startedBy, "startedBy");
		Objects.requireNonNull(startBefore, "startBefore");
	}

	/** Without the sender: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "RunAtItsTurn[run=" + run + ", workflowKey=" + workflowKey + ", startBefore=" + startBefore + "]";
	}

}
