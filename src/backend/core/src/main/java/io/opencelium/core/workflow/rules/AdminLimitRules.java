package io.opencelium.core.workflow.rules;

import java.math.BigInteger;

import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.shared.JsonComparison;
import io.opencelium.core.workflow.shared.WorkflowSettings;
import io.opencelium.core.workflow.shared.WorkflowSettings.FullLog;

/**
 * The rules of the admin limits for the settings of a workflow. A number is above its limit when it is larger than the
 * limit. A full log that is turned on is above its limit when an installation admin does not permit it. A setting without
 * a choice gives nothing, also when its default is above the limit, and a choice with an incorrect JSON type is an error
 * of the rules of the fields.
 * <p>
 * An installation admin can lower a limit after the save, and that must not stop each later save of the workflow. So the
 * rules compare each choice alone with the stored one: a new or changed choice above its limit is an error, and a choice
 * without a change is a warning.
 * <p>
 * The message has the setting key and the limit, because only an installation admin can read the limit in the settings
 * API. It holds no value of the workflow.
 */
final class AdminLimitRules {

	private AdminLimitRules() {
	}

	/**
	 * @param settings the settings of a body, a JSON object
	 * @param stored   the choices of the stored workflow; without a choice for a new workflow
	 */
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

	/** Compares the exact number, because a number of a body can need more bits than the number type of its setting. */
	private static boolean isAbove(JsonPart choice, long limit) {
		return ValueRules.wholeNumberOf(choice)
			.filter(number -> number.compareTo(BigInteger.valueOf(limit)) > 0)
			.isPresent();
	}

	/**
	 * @param stored the stored choice of the same setting; {@code null} when there is none
	 * @param limit  the sentence of the message that names the setting key and the limit
	 */
	private static void add(JsonPart choice, Object stored, String limit, Findings findings) {
		String message = CheckCode.ABOVE_ADMIN_LIMIT.message() + " " + limit;
		if (JsonComparison.isSameValue(choice.value(), stored)) {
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
