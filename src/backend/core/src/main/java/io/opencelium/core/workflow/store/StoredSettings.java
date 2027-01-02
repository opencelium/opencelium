package io.opencelium.core.workflow.store;

import io.opencelium.core.workflow.shared.SecondStart;
import io.opencelium.core.workflow.shared.WorkflowSettings;

/**
 * The component names are the names of the stored fields: after a rename, core does not find the choices of a stored
 * workflow.
 */
record StoredSettings(String timeZone, Long maxDurationSeconds, String secondStart, Integer keepLogDataDays) {

	static final String TIME_ZONE = "timeZone";

	static final String SECOND_START = "secondStart";

	static final StoredSettings NO_CHOICE = new StoredSettings(null, null, null, null);

	static StoredSettings of(WorkflowSettings settings) {
		return new StoredSettings(settings.timeZone(), settings.maxDurationSeconds(),
				settings.secondStart() == null ? null : settings.secondStart().text(), settings.keepLogDataDays());
	}

	WorkflowSettings toSettings() {
		return new WorkflowSettings(timeZone, maxDurationSeconds, secondStart == null ? null : knownSecondStart(),
				keepLogDataDays);
	}

	private SecondStart knownSecondStart() {
		return SecondStart.of(secondStart)
			.orElseThrow(() -> new IllegalStateException("The stored settings of the workflow have an unknown result of a"
					+ " second start."));
	}

}
