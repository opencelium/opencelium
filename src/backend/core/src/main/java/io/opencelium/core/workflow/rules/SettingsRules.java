package io.opencelium.core.workflow.rules;

import io.opencelium.core.workflow.shared.SecondStart;
import io.opencelium.core.workflow.shared.WorkflowSettings;
import io.opencelium.core.workflow.shared.WorkflowSettings.FullLog;
import io.opencelium.core.workflow.shared.ZoneName;

import static io.opencelium.core.workflow.rules.FieldTable.Field.optional;

/**
 * The rules of the settings of a workflow. Each setting is optional, and a workflow without a setting is correct. The
 * largest number of each setting is the end of its number type, so that core never keeps another number than the body has.
 */
final class SettingsRules {

	private static final long MIN_DURATION_SECONDS = 1;

	private static final int MIN_FULL_LOGS = 0;

	private static final FieldTable FULL_LOG = FieldTable.of(optional(FullLog.ENABLED, ValueRules::truthValue),
			optional(FullLog.KEEP_SUCCESSFUL, ValueRules.wholeNumber(MIN_FULL_LOGS, Integer.MAX_VALUE)),
			optional(FullLog.KEEP_FAILED, ValueRules.wholeNumber(MIN_FULL_LOGS, Integer.MAX_VALUE)));

	private static final FieldTable SETTINGS = FieldTable.of(
			optional(WorkflowSettings.TIME_ZONE, ValueRules.textWith(ZoneName::isZoneName)),
			optional(WorkflowSettings.MAX_DURATION_SECONDS,
					ValueRules.wholeNumber(MIN_DURATION_SECONDS, Long.MAX_VALUE)),
			optional(WorkflowSettings.SECOND_START, ValueRules.textWith(text -> SecondStart.of(text).isPresent())),
			optional(WorkflowSettings.FULL_LOG, ValueRules.object(FULL_LOG::examine)));

	private SettingsRules() {
	}

	/** @param settings the settings of a body, a JSON object */
	static void examine(JsonPart settings, Findings errors) {
		SETTINGS.examine(settings, errors);
	}

}
