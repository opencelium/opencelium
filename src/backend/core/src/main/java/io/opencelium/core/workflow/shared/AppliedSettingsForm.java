package io.opencelium.core.workflow.shared;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The JSON form of the applied settings in the read form of a workflow. Each field has a value.
 *
 * @param timeZone           a zone name, or an offset when the host of core has no zone name
 * @param maxDurationSeconds the longest run time in seconds
 * @param secondStart        the text of the result of a second start, the same for each kind of start that is not a
 *                           test run
 * @param fullLog            the settings of the full log
 */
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
		@Schema(description = "The settings of the full log.") FullLogForm fullLog) {

	static AppliedSettingsForm of(AppliedSettings settings) {
		AppliedSettings.FullLog fullLog = settings.fullLog();
		return new AppliedSettingsForm(settings.timeZone(), settings.maxDurationSeconds(),
				settings.secondStart().text(),
				new FullLogForm(fullLog.enabled(), fullLog.keepSuccessful(), fullLog.keepFailed()));
	}

	/**
	 * @param enabled        {@code true} when the run log keeps the requests and the responses
	 * @param keepSuccessful the number of full logs of successful runs that core keeps
	 * @param keepFailed     the number of full logs of failed runs that core keeps
	 */
	@Schema(name = "WorkflowAppliedFullLog", description = "The settings of the full log, which has the requests and the"
			+ " responses of a run.")
	record FullLogForm(
			@Schema(description = "With true, the run log keeps the requests and the responses. It is false without a"
					+ " choice of the workflow, and when the installation does not permit a full log.") boolean enabled,
			@Schema(description = "The number of full logs of successful runs that core keeps.") int keepSuccessful,
			@Schema(description = "The number of full logs of failed runs that core keeps.") int keepFailed) {

	}

}
