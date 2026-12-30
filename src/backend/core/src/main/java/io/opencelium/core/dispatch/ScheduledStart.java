package io.opencelium.core.dispatch;

import java.time.Instant;

/// `dueAt` is the time of the cron rule. A schedule gets only 1 run for it.
public record ScheduledStart(String workflowKey, String schedule, String name, Instant dueAt) {

	/// Without the name: a log line can show the text of a record.
	@Override
	public String toString() {
		return "ScheduledStart[workflowKey=" + workflowKey + ", schedule=" + schedule + ", dueAt=" + dueAt + "]";
	}

}
