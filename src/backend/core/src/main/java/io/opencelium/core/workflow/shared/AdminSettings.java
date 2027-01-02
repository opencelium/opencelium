package io.opencelium.core.workflow.shared;

import java.time.Duration;

public record AdminSettings(String timeZone, int maxDurationHours, int keepDays) {

	public static final String MAX_DURATION_HOURS = "runs.max-duration-hours";

	public static final String KEEP_DAYS = "runs.keep-days";

	public long maxDurationSeconds() {
		return Duration.ofHours(maxDurationHours).toSeconds();
	}

}
