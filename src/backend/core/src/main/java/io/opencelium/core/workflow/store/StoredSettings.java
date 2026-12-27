package io.opencelium.core.workflow.store;

import io.opencelium.core.workflow.shared.SecondStart;
import io.opencelium.core.workflow.shared.WorkflowSettings;
import io.opencelium.core.workflow.shared.WorkflowSettings.FullLog;

/**
 * The settings of a workflow in the form that the database keeps, with only the choices of the OpenCelium user: the
 * database has no field for a component with {@code null}. The components have the names of the stored fields.
 *
 * @param timeZone           the zone name; core does not examine it at a read
 * @param maxDurationSeconds the longest run time in seconds
 * @param secondStart        the text of the result of a second start: {@code parallel}, {@code wait} or {@code skip}
 * @param fullLog            the choices for the full log; {@code null} when there is none
 */
record StoredSettings(String timeZone, Long maxDurationSeconds, String secondStart, StoredFullLog fullLog) {

	/** The stored field with the text of the result of a second start. */
	static final String SECOND_START = "secondStart";

	/** The settings of a workflow without a choice. */
	static final StoredSettings NO_CHOICE = new StoredSettings(null, null, null, null);

	static StoredSettings of(WorkflowSettings settings) {
		FullLog fullLog = settings.fullLog();
		return new StoredSettings(settings.timeZone(), settings.maxDurationSeconds(),
				settings.secondStart() == null ? null : settings.secondStart().text(),
				fullLog.equals(FullLog.NO_CHOICE) ? null
						: new StoredFullLog(fullLog.enabled(), fullLog.keepSuccessful(), fullLog.keepFailed()));
	}

	/**
	 * @return the choices of the workflow
	 * @throws IllegalStateException when the stored result of a second start is none that core knows; the text names no
	 *                               stored value
	 */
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

	/**
	 * The choices for the full log, 1 or more. The components have the names of the stored fields, and {@code null} is no
	 * choice.
	 *
	 * @param enabled        {@code true} when the run log keeps the requests and the responses
	 * @param keepSuccessful the number of full logs of successful runs
	 * @param keepFailed     the number of full logs of failed runs
	 */
	record StoredFullLog(Boolean enabled, Integer keepSuccessful, Integer keepFailed) {

	}

}
