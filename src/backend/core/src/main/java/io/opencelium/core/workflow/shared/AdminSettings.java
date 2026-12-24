package io.opencelium.core.workflow.shared;

import java.time.Duration;

/**
 * The values of the admin settings that the settings of a workflow need: the time zone of the tenant, and the 3 admin
 * limits of the installation. The definitions of the admin limits and the messages about a choice above one of them use
 * the same setting keys.
 *
 * @param timeZone         the zone name of the tenant; {@code null} when the tenant has none
 * @param maxDurationHours the longest run time of each workflow in hours
 * @param fullLogPermitted {@code true} when a workflow can have a full log
 * @param maxFullLogs      the largest number of full logs of successful runs, and the largest number of full logs of
 *                         failed runs
 */
public record AdminSettings(String timeZone, int maxDurationHours, boolean fullLogPermitted, int maxFullLogs) {

	/** The setting key of the longest run time of each workflow in hours. */
	public static final String MAX_DURATION_HOURS = "runs.max-duration-hours";

	/** The setting key of the permission for a full log. */
	public static final String FULL_LOG_PERMITTED = "runs.full-log-permitted";

	/** The setting key of the largest number of full logs of 1 workflow, for each result of a run. */
	public static final String MAX_FULL_LOGS = "runs.max-full-logs";

	/** @return the longest run time of each workflow in seconds, which needs 64 bits for a large number of hours */
	public long maxDurationSeconds() {
		return Duration.ofHours(maxDurationHours).toSeconds();
	}

}
