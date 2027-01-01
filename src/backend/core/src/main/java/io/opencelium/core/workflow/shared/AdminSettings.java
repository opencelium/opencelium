package io.opencelium.core.workflow.shared;

import java.time.Duration;

public record AdminSettings(String timeZone, int maxDurationHours, boolean fullLogPermitted, int maxFullLogs) {

	public static final String MAX_DURATION_HOURS = "runs.max-duration-hours";

	public static final String FULL_LOG_PERMITTED = "runs.full-log-permitted";

	public static final String MAX_FULL_LOGS = "runs.max-full-logs";

	public AdminSettings(String timeZone, int maxDurationHours, int maxFullLogs) {
		this(timeZone, maxDurationHours, true, maxFullLogs);
	}

	public long maxDurationSeconds() {
		return Duration.ofHours(maxDurationHours).toSeconds();
	}

}
