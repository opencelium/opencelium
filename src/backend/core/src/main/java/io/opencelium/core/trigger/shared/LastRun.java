package io.opencelium.core.trigger.shared;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import io.opencelium.core.monitoring.RunOfASchedule;

@Schema(name = "TriggerLastRun",
		description = "The newest run of a schedule or a webhook whose stored run record is not damaged.")
public record LastRun(@Schema(description = "The run ID.") String run,
		@Schema(description = "The time of the start in ISO 8601 and in UTC, for example 2030-01-02T01:30:00Z.")
		String requestedAt,
		@Schema(description = "The state of the run: waiting, running, completed, failed or stopped.") String state) {

	public static @Nullable LastRun of(@Nullable RunOfASchedule run) {
		return run == null ? null : new LastRun(run.run(), run.requestedAt().toString(), run.state().text());
	}

}
