package io.opencelium.core.workflow.store;

import io.opencelium.core.workflow.shared.SecondStart;
import io.opencelium.core.workflow.shared.WorkflowSettings;
import io.opencelium.core.workflow.shared.WorkflowSettings.FullLog;

/**
 * The component names, also those of {@link StoredFullLog}, are the names of the stored fields: after a rename, core
 * does not find the choices of a stored workflow.
 */
record StoredSettings(String timeZone, Long maxDurationSeconds, String secondStart, StoredFullLog fullLog) {

	static final String TIME_ZONE = "timeZone";

	static final String SECOND_START = "secondStart";

	static final StoredSettings NO_CHOICE = new StoredSettings(null, null, null, null);

	static StoredSettings of(WorkflowSettings settings) {
		FullLog fullLog = settings.fullLog();
		return new StoredSettings(settings.timeZone(), settings.maxDurationSeconds(),
				settings.secondStart() == null ? null : settings.secondStart().text(),
				fullLog.equals(FullLog.NO_CHOICE) ? null
						: new StoredFullLog(fullLog.enabled(), fullLog.keepSuccessful(), fullLog.keepFailed()));
	}

	WorkflowSettings toSettings() {
		return new WorkflowSettings(timeZone, maxDurationSeconds, secondStart == null ? null : knownSecondStart(),
				fullLog == null ? FullLog.NO_CHOICE
						: new FullLog(fullLog.enabled(), fullLog.keepSuccessful(), fullLog.keepFailed()));
	}

	private SecondStart knownSecondStart() {
		return SecondStart.of(secondStart)
			.orElseThrow(() -> new IllegalStateException("The stored settings of the workflow have an unknown result of a"
					+ " second start."));
	}

	record StoredFullLog(Boolean enabled, Integer keepSuccessful, Integer keepFailed) {

	}

}
