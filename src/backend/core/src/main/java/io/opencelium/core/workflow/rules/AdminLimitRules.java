package io.opencelium.core.workflow.rules;

import java.math.BigInteger;

import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.shared.JsonComparison;
import io.opencelium.core.workflow.shared.WorkflowSettings;

final class AdminLimitRules {

	private AdminLimitRules() {
	}

	static void examine(JsonPart settings, WorkflowSettings stored, AdminSettings limits, Findings findings) {
		JsonPart duration = settings.at(WorkflowSettings.MAX_DURATION_SECONDS);
		if (isAbove(duration, limits.maxDurationSeconds())) {
			add(duration, stored.maxDurationSeconds(),
					permitsAtMost(AdminSettings.MAX_DURATION_HOURS, withUnit(limits.maxDurationHours(), "hour")),
					findings);
		}
		JsonPart logDataDays = settings.at(WorkflowSettings.KEEP_LOG_DATA_DAYS);
		if (isAbove(logDataDays, limits.keepDays())) {
			add(logDataDays, stored.keepLogDataDays(),
					permitsAtMost(AdminSettings.KEEP_DAYS, withUnit(limits.keepDays(), "day")), findings);
		}
	}

	/**
	 * Compares the exact number: {@link SettingsRules} has no largest number, so only this rule stops a number that
	 * does not fit into the type of its setting.
	 */
	private static boolean isAbove(JsonPart choice, long limit) {
		return ValueRules.wholeNumberOf(choice)
			.filter(number -> number.compareTo(BigInteger.valueOf(limit)) > 0)
			.isPresent();
	}

	private static void add(JsonPart choice, Object stored, String limit, Findings findings) {
		String message = CheckCode.ABOVE_ADMIN_LIMIT.message() + " " + limit;
		if (JsonComparison.isSameValue(choice.value(), stored)) {
			// An installation admin can lower a limit after the save, and that must not stop each later save of the
			// workflow.
			findings.addWarning(choice, CheckCode.ABOVE_ADMIN_LIMIT, message);
		}
		else {
			findings.add(choice, CheckCode.ABOVE_ADMIN_LIMIT, message);
		}
	}

	private static String permitsAtMost(String settingKey, String limit) {
		return "The setting " + settingKey + " permits at most " + limit + ".";
	}

	private static String withUnit(int number, String unit) {
		return number + " " + unit + (number == 1 ? "" : "s");
	}

}
