package io.opencelium.core.workflow.shared;

/**
 * The settings that the next run of a workflow uses, when it is not a test run: for each setting the choice of the
 * OpenCelium user, the admin limit or the default. Thus each component has a value.
 *
 * @param timeZone           the time zone of the schedules and of the date functions: a zone name, or an offset when
 *                           the host of core has no zone name
 * @param maxDurationSeconds the longest run time in seconds; the largest admin limit needs 64 bits
 * @param secondStart        the result of a second start, the same for each kind of start that is not a test run
 * @param fullLog            the settings of the full log
 */
public record AppliedSettings(String timeZone, long maxDurationSeconds, SecondStart secondStart, FullLog fullLog) {

	/**
	 * The settings of the full log, which has the requests and the responses of a run.
	 *
	 * @param enabled        {@code true} when the run log keeps the requests and the responses
	 * @param keepSuccessful the number of full logs of successful runs that core keeps
	 * @param keepFailed     the number of full logs of failed runs that core keeps
	 */
	public record FullLog(boolean enabled, int keepSuccessful, int keepFailed) {

	}

}
