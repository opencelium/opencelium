package io.opencelium.core.trigger.schedule;

import java.time.Instant;

public record DueSchedule(String key, String workflowKey, String name, String cron, Instant nextRunAt) {

}
