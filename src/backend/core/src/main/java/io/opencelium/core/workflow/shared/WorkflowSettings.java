package io.opencelium.core.workflow.shared;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The settings of 1 workflow, with only the choices of the OpenCelium user: a component with {@code null} is no choice.
 * The value does not examine a choice, because the rules of a workflow do that at each save. A stored time zone can be
 * unknown after a change to another Java, and a read of the workflow must still give it.
 *
 * @param timeZone           the zone name of the schedules and of the date functions
 * @param maxDurationSeconds the longest run time in seconds
 * @param secondStart        the result of a second start
 * @param fullLog            the choices for the full log, never {@code null}
 */
public record WorkflowSettings(String timeZone, Long maxDurationSeconds, SecondStart secondStart, FullLog fullLog) {

	/** The field of the settings with the zone name. */
	public static final String TIME_ZONE = "timeZone";

	/** The field of the settings with the longest run time. */
	public static final String MAX_DURATION_SECONDS = "maxDurationSeconds";

	/** The field of the settings with the text of a {@link SecondStart}. */
	public static final String SECOND_START = "secondStart";

	/** The field of the settings with the object of the full log. */
	public static final String FULL_LOG = "fullLog";

	/** The settings of a workflow without a choice. */
	public static final WorkflowSettings NO_CHOICE = new WorkflowSettings(null, null, null, FullLog.NO_CHOICE);

	public WorkflowSettings {
		Objects.requireNonNull(fullLog, "fullLog");
	}

	/**
	 * @param settings the field {@code settings} of the body of a workflow without an error, so each field has its JSON type
	 *                 and each number fits its component
	 * @return the choices of the body; an empty object of the full log holds none
	 */
	public static WorkflowSettings of(Map<?, ?> settings) {
		return new WorkflowSettings((String) settings.get(TIME_ZONE),
				settings.get(MAX_DURATION_SECONDS) instanceof Number seconds ? Long.valueOf(seconds.longValue()) : null,
				settings.get(SECOND_START) instanceof String text ? SecondStart.of(text).orElseThrow() : null,
				settings.get(FULL_LOG) instanceof Map<?, ?> fullLog ? FullLog.of(fullLog) : FullLog.NO_CHOICE);
	}

	/**
	 * @return the JSON form, with a field for each choice and no other field; empty without a choice. {@link #of} gives the
	 *         same settings again.
	 */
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

	/**
	 * The choices for the full log, which has the requests and the responses of a run. A component with {@code null} is no
	 * choice.
	 *
	 * @param enabled        {@code true} when the run log keeps the requests and the responses
	 * @param keepSuccessful the number of full logs of successful runs that core keeps
	 * @param keepFailed     the number of full logs of failed runs that core keeps
	 */
	public record FullLog(Boolean enabled, Integer keepSuccessful, Integer keepFailed) {

		/** The field of the full log that turns it on. */
		public static final String ENABLED = "enabled";

		/** The field of the full log with the number for successful runs. */
		public static final String KEEP_SUCCESSFUL = "keepSuccessful";

		/** The field of the full log with the number for failed runs. */
		public static final String KEEP_FAILED = "keepFailed";

		/** The full log of a workflow without a choice for it. */
		public static final FullLog NO_CHOICE = new FullLog(null, null, null);

		private static FullLog of(Map<?, ?> fullLog) {
			return new FullLog((Boolean) fullLog.get(ENABLED), numberAt(KEEP_SUCCESSFUL, fullLog),
					numberAt(KEEP_FAILED, fullLog));
		}

		/** A patch can move the longest run time to this field, so the number can also be a {@link Long}. */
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
