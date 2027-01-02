package io.opencelium.core.workflow.shared;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Must not examine the time zone: a stored zone name can be unknown after a change to another Java, and a read of the
 * workflow must still give it.
 */
public record WorkflowSettings(String timeZone, Long maxDurationSeconds, SecondStart secondStart,
		Integer keepLogDataDays) {

	public static final String TIME_ZONE = "timeZone";

	public static final String MAX_DURATION_SECONDS = "maxDurationSeconds";

	public static final String SECOND_START = "secondStart";

	public static final String KEEP_LOG_DATA_DAYS = "keepLogDataDays";

	public static final WorkflowSettings NO_CHOICE = new WorkflowSettings(null, null, null, null);

	/** No cast of the 2 numbers: a JSON Patch can move the longest run time, a {@link Long}, to the days, and back. */
	public static WorkflowSettings of(Map<?, ?> settings) {
		return new WorkflowSettings((String) settings.get(TIME_ZONE),
				settings.get(MAX_DURATION_SECONDS) instanceof Number seconds ? Long.valueOf(seconds.longValue()) : null,
				settings.get(SECOND_START) instanceof String text ? SecondStart.of(text).orElseThrow() : null,
				settings.get(KEEP_LOG_DATA_DAYS) instanceof Number days ? Integer.valueOf(days.intValue()) : null);
	}

	public Map<String, Object> toFields() {
		Map<String, Object> fields = new LinkedHashMap<>();
		putChoice(fields, TIME_ZONE, timeZone);
		putChoice(fields, MAX_DURATION_SECONDS, maxDurationSeconds);
		putChoice(fields, SECOND_START, secondStart == null ? null : secondStart.text());
		putChoice(fields, KEEP_LOG_DATA_DAYS, keepLogDataDays);
		return fields;
	}

	private static void putChoice(Map<String, Object> fields, String field, Object choice) {
		if (choice != null) {
			fields.put(field, choice);
		}
	}

}
