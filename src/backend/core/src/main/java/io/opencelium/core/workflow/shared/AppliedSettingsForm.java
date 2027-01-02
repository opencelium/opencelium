package io.opencelium.core.workflow.shared;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "WorkflowAppliedSettings", description = "The settings that the next run of the workflow uses, when it is"
		+ " not a test run. Each one is the choice of the workflow. Without a choice, it is the default. When the choice or"
		+ " the default is above an admin limit of the installation, it is the admin limit.")
record AppliedSettingsForm(
		@Schema(description = "The time zone of the schedules and of the date functions. Without a choice of the workflow,"
				+ " it is the time zone of the tenant, and without that one the time zone of the host of core. The time"
				+ " zone of a host can be only an offset, for example GMT+01:00.") String timeZone,
		@Schema(description = "The longest run time in seconds. Without a choice of the workflow, it is the admin limit.")
		long maxDurationSeconds,
		@Schema(description = "The result of a start of a workflow that has an open run, for each start that is not a"
				+ " test run. With parallel, the new run starts immediately. With wait, it starts after the open run. With"
				+ " skip, it does not start. Without a choice of the workflow, it is parallel.",
				allowableValues = { "parallel", "wait", "skip" }) String secondStart,
		@Schema(description = "The number of days that a run keeps the requests, the responses and the values of its run log"
				+ " after its end. The newest runs with an error and the newest test runs keep them longer. Without a choice"
				+ " of the workflow, it is 7.") int keepLogDataDays) {

	static AppliedSettingsForm of(AppliedSettings settings) {
		return new AppliedSettingsForm(settings.timeZone(), settings.maxDurationSeconds(),
				settings.secondStart().text(), settings.keepLogDataDays());
	}

}
