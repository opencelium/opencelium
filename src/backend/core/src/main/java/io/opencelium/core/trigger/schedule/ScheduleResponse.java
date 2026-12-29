package io.opencelium.core.trigger.schedule;

import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.WorkflowForTrigger;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "Schedule", description = "The read form of a schedule. Each field is in the body, also a field with"
		+ " null.")
record ScheduleResponse(@Schema(description = "The schedule key.") String key,
		@Schema(description = "The workflow of the schedule.") WorkflowOfTheSchedule workflow,
		@Schema(description = "The schedule name.") String name,
		@Schema(description = "The cron rule, as the last make or change gave it.") String cron,
		@Schema(description = PreviewResponse.TIME_ZONE_TEXT) String timeZone,
		@Schema(description = "true when the schedule is on.") boolean enabled,
		@Schema(description = "The next time of the cron rule in ISO 8601 and in UTC, for example 2030-01-03T01:30:00Z,"
				+ " or null when the schedule is off, or when the cron rule has no time in the next 10 years any more."
				+ " After a changed time zone of the workflow, this time stays.")
		@Nullable String nextRunAt,
		@Schema(description = "The access level of the OpenCelium user on the workflow: view, execute, edit, delete or"
				+ " admin.") String access) {

	static ScheduleResponse of(ScheduleView schedule) {
		WorkflowForTrigger workflow = schedule.workflow();
		return new ScheduleResponse(schedule.key(), new WorkflowOfTheSchedule(workflow.key(), workflow.name()),
				schedule.name(), schedule.cron(), workflow.timeZone(), schedule.enabled(),
				schedule.nextRunAt() == null ? null : schedule.nextRunAt().toString(),
				workflow.access().name().toLowerCase(Locale.ROOT));
	}

	/// Without the 2 names: Spring writes the body of a response to the log.
	@Override
	public String toString() {
		return "ScheduleResponse[key=" + key + ", access=" + access + "]";
	}

	@Schema(name = "ScheduleWorkflow", description = "The workflow of a schedule.")
	record WorkflowOfTheSchedule(@Schema(description = "The workflow key.") String key,
			@Schema(description = "The workflow name.") String name) {

	}

}
