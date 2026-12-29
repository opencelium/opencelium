package io.opencelium.core.workflow.rules;

import java.math.BigInteger;

import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.shared.JsonComparison;
import io.opencelium.core.workflow.shared.WorkflowSettings;
import io.opencelium.core.workflow.shared.WorkflowSettings.FullLog;

final class AdminLimitRules {

	private AdminLimitRules() {
	}

	static void examine(JsonPart settings, WorkflowSettings stored, AdminSettings limits, Findings findings) {
		JsonPart duration = settings.at(WorkflowSettings.MAX_DURATION_SECONDS);
		if (isAbove(duration, limits.maxDurationSeconds())) {
			add(duration, stored.maxDurationSeconds(),
					permitsAtMost(AdminSettings.MAX_DURATION_HOURS, hours(limits.maxDurationHours())), findings);
		}
		JsonPart fullLog = settings.at(WorkflowSettings.FULL_LOG);
		JsonPart enabled = fullLog.at(FullLog.ENABLED);
		if (Boolean.TRUE.equals(enabled.value()) && !limits.fullLogPermitted()) {
			add(enabled, stored.fullLog().enabled(),
					"The setting " + AdminSettings.FULL_LOG_PERMITTED + " does not permit a full log.", findings);
		}
		numberOfFullLogs(fullLog.at(FullLog.KEEP_SUCCESSFUL), stored.fullLog().keepSuccessful(), limits, findings);
		numberOfFullLogs(fullLog.at(FullLog.KEEP_FAILED), stored.fullLog().keepFailed(), limits, findings);
	}

	private static void numberOfFullLogs(JsonPart choice, Integer stored, AdminSettings limits, Findings findings) {
		if (isAbove(choice, limits.maxFullLogs())) {
			add(choice, stored, permitsAtMost(AdminSettings.MAX_FULL_LOGS, String.valueOf(limits.maxFullLogs())),
					findings);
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

	private static String hours(int number) {
		return number + (number == 1 ? " hour" : " hours");
	}

}
