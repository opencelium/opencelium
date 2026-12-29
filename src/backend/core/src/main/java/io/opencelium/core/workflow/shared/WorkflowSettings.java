package io.opencelium.core.workflow.shared;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Must not examine the time zone: a stored zone name can be unknown after a change to another Java, and a read of the
 * workflow must still give it.
 */
public record WorkflowSettings(String timeZone, Long maxDurationSeconds, SecondStart secondStart, FullLog fullLog) {

	public static final String TIME_ZONE = "timeZone";

	public static final String MAX_DURATION_SECONDS = "maxDurationSeconds";

	public static final String SECOND_START = "secondStart";

	public static final String FULL_LOG = "fullLog";

	public static final WorkflowSettings NO_CHOICE = new WorkflowSettings(null, null, null, FullLog.NO_CHOICE);

	public WorkflowSettings {
		Objects.requireNonNull(fullLog, "fullLog");
	}

	public static WorkflowSettings of(Map<?, ?> settings) {
		return new WorkflowSettings((String) settings.get(TIME_ZONE),
				settings.get(MAX_DURATION_SECONDS) instanceof Number seconds ? Long.valueOf(seconds.longValue()) : null,
				settings.get(SECOND_START) instanceof String text ? SecondStart.of(text).orElseThrow() : null,
				settings.get(FULL_LOG) instanceof Map<?, ?> fullLog ? FullLog.of(fullLog) : FullLog.NO_CHOICE);
	}

	public Map<String, Object> toFields() {
		Map<String, Object> fields = new LinkedHashMap<>();
		putChoice(fields, TIME_ZONE, timeZone);
		putChoice(fields, MAX_DURATION_SECONDS, maxDurationSeconds);
		putChoice(fields, SECOND_START, secondStart == null ? null : secondStart.text());
		putChoice(fields, FULL_LOG, fullLog.equals(FullLog.NO_CHOICE) ? null : fullLog.toFields());
		return fields;
	}

	private static void putChoice(Map<String, Object> fields, String field, Object choice) {
		if (choice != null) {
			fields.put(field, choice);
		}
	}

	public record FullLog(Boolean enabled, Integer keepSuccessful, Integer keepFailed) {

		public static final String ENABLED = "enabled";

		public static final String KEEP_SUCCESSFUL = "keepSuccessful";

		public static final String KEEP_FAILED = "keepFailed";

		public static final FullLog NO_CHOICE = new FullLog(null, null, null);

		private static FullLog of(Map<?, ?> fullLog) {
			return new FullLog((Boolean) fullLog.get(ENABLED), numberAt(KEEP_SUCCESSFUL, fullLog),
					numberAt(KEEP_FAILED, fullLog));
		}

		/** No cast to {@link Integer}: a JSON Patch can move the longest run time, a {@link Long}, to this field. */
		private static Integer numberAt(String field, Map<?, ?> fullLog) {
			return fullLog.get(field) instanceof Number number ? Integer.valueOf(number.intValue()) : null;
		}

		private Map<String, Object> toFields() {
			Map<String, Object> fields = new LinkedHashMap<>();
			putChoice(fields, ENABLED, enabled);
			putChoice(fields, KEEP_SUCCESSFUL, keepSuccessful);
			putChoice(fields, KEEP_FAILED, keepFailed);
			return fields;
		}

	}

}
