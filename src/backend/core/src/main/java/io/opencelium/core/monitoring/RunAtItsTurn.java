package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/** The user ID of the sender is null only for a run whose kind has no sender. */
public record RunAtItsTurn(String run, String workflowKey, @Nullable String senderId, StartedBy startedBy,
		Instant startBefore) {

	public RunAtItsTurn {
		Objects.requireNonNull(run, "run");
		Objects.requireNonNull(workflowKey, "workflowKey");
		Objects.requireNonNull(startedBy, "startedBy");
		Objects.requireNonNull(startBefore, "startBefore");
		if (startedBy.hasSender()) {
			Objects.requireNonNull(senderId, "senderId");
		}
	}

	/** Without the sender: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "RunAtItsTurn[run=" + run + ", workflowKey=" + workflowKey + ", startBefore=" + startBefore + "]";
	}

}
