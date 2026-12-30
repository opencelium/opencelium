package io.opencelium.core.trigger.schedule;

import java.time.Instant;
import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import io.opencelium.core.monitoring.RunOfASchedule;
import io.opencelium.core.monitoring.RunsOfASchedule;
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
		@Schema(description = "The newest run of the schedule, or null when the schedule has no run. Core leaves out a"
				+ " run whose stored run record is damaged.")
		@Nullable LastRun lastRun,
		@Schema(description = "The number of the failed runs after the last completed run. A run that waits, is open or was"
				+ " stopped does not count and does not end the sequence. Core leaves out a run whose stored run record is"
				+ " damaged. Core examines only the newest "
				+ RunsOfASchedule.MOST_EXAMINED_RUNS + " runs, so " + RunsOfASchedule.MOST_EXAMINED_RUNS + " means "
				+ RunsOfASchedule.MOST_EXAMINED_RUNS + " or more.")
		int failedInSequence,
		@Schema(description = "The times of the cron rule at which core started no run. Core does not try such a start"
				+ " again, and it keeps no run record. A changed cron rule and a changed switch set the count back to 0.")
		Skipped skipped,
		@Schema(description = "The access level of the OpenCelium user on the workflow: view, execute, edit, delete or"
				+ " admin.") String access) {

	static ScheduleResponse of(ScheduleWithRuns found) {
		ScheduleView schedule = found.schedule();
		WorkflowForTrigger workflow = schedule.workflow();
		return new ScheduleResponse(schedule.key(), new WorkflowOfTheSchedule(workflow.key(), workflow.name()),
				schedule.name(), schedule.cron(), workflow.timeZone(), schedule.enabled(),
				textOf(schedule.nextRunAt()), LastRun.of(found.runs().lastRun()), found.runs().failedInSequence(),
				Skipped.of(schedule.skipped()),
				workflow.access().name().toLowerCase(Locale.ROOT));
	}

	private static @Nullable String textOf(@Nullable Instant time) {
		return time == null ? null : time.toString();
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

	@Schema(name = "ScheduleLastRun", description = "The newest run of a schedule whose stored run record is not damaged.")
	record LastRun(@Schema(description = "The run ID.") String run,
			@Schema(description = "The time of the start in ISO 8601 and in UTC, for example 2030-01-02T01:30:00Z. It can be"
					+ " later than the time of the cron rule.") String requestedAt,
			@Schema(description = "The state of the run: waiting, running, completed, failed or stopped.") String state) {

		private static @Nullable LastRun of(@Nullable RunOfASchedule run) {
			return run == null ? null : new LastRun(run.run(), run.requestedAt().toString(), run.state().text());
		}

	}

	@JsonInclude(JsonInclude.Include.ALWAYS)
	@Schema(name = "ScheduleSkippedStarts", description = "The skipped starts of a schedule.")
	record Skipped(@Schema(description = "The number of the skipped starts.") long count,
			@Schema(description = "The time at which core refused the last skipped start in ISO 8601 and in UTC, for example"
					+ " 2030-01-01T10:05:00Z, or null when the count is 0. It can be later than the time of the cron rule.")
			@Nullable String lastAt,
			@Schema(description = "The reason of the last skipped start: run-skipped (another run of the workflow waited or"
					+ " was open, and the workflow has the choice skip for its second start) or too-many-waiting (the run"
					+ " queue was full); null when the count is 0.") @Nullable String code) {

		private static Skipped of(SkippedStarts skipped) {
			return new Skipped(skipped.count(), textOf(skipped.lastAt()), skipped.code());
		}

	}

}
