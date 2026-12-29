package io.opencelium.core.trigger.schedule;

import java.time.Instant;

public record DueSchedule(String key, String workflowKey, String name, String cron, Instant nextRunAt) {

	/// Without the name: a log line can show the text of a record.
	@Override
	public String toString() {
		return "DueSchedule[key=" + key + ", workflowKey=" + workflowKey + ", nextRunAt=" + nextRunAt + "]";
	}

}
