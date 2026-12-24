package io.opencelium.core.workflow.shared;

import java.time.Duration;

/**
 * The values of the admin settings that the settings of a workflow need: the time zone of the tenant, and the 3 admin
 * limits of the installation.
 *
 * @param timeZone         the zone name of the tenant; {@code null} when the tenant has none
 * @param maxDurationHours the longest run time of each workflow in hours
 * @param fullLogPermitted {@code true} when a workflow can have a full log
 * @param maxFullLogs      the largest number of full logs of successful runs, and the largest number of full logs of
 *                         failed runs
 */
public record AdminSettings(String timeZone, int maxDurationHours, boolean fullLogPermitted, int maxFullLogs) {

	/** @return the longest run time of each workflow in seconds, which needs 64 bits for a large number of hours */
	public long maxDurationSeconds() {
		return Duration.ofHours(maxDurationHours).toSeconds();
	}

}
