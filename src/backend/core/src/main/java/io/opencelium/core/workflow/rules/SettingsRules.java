package io.opencelium.core.workflow.rules;

import io.opencelium.core.workflow.shared.SecondStart;
import io.opencelium.core.workflow.shared.WorkflowSettings;
import io.opencelium.core.workflow.shared.ZoneName;

import static io.opencelium.core.workflow.rules.FieldTable.Field.optional;

final class SettingsRules {

	private static final long MIN_DURATION_SECONDS = 1;

	private static final int MIN_LOG_DATA_DAYS = 0;

	private static final FieldTable SETTINGS = FieldTable.of(
			optional(WorkflowSettings.TIME_ZONE, ValueRules.textWith(ZoneName::isZoneName)),
			optional(WorkflowSettings.MAX_DURATION_SECONDS, ValueRules.wholeNumberFrom(MIN_DURATION_SECONDS)),
			optional(WorkflowSettings.SECOND_START, ValueRules.textWith(text -> SecondStart.of(text).isPresent())),
			optional(WorkflowSettings.KEEP_LOG_DATA_DAYS, ValueRules.wholeNumberFrom(MIN_LOG_DATA_DAYS)));

	private SettingsRules() {
	}

	static void examine(JsonPart settings, Findings errors) {
		SETTINGS.examine(settings, errors);
	}

}
