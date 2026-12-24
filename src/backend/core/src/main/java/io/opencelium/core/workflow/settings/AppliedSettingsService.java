package io.opencelium.core.workflow.settings;

import java.time.ZoneId;

import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.shared.AppliedSettings;
import io.opencelium.core.workflow.shared.AppliedSettings.SecondStarts;
import io.opencelium.core.workflow.shared.SecondStart;
import io.opencelium.core.workflow.shared.WorkflowSettings;

/**
 * Gives the applied settings of a workflow: the settings that its next run uses. A read of a workflow and a run get
 * them from the same calculation, so a run does what the read shows.
 */
public class AppliedSettingsService {

	/**
	 * The second start of a workflow without a choice. The next start from a schedule does the same work, so core can skip
	 * one. A skipped start from a webhook or from an OpenCelium user would lose its data.
	 */
	private static final SecondStarts DEFAULT_SECOND_STARTS = new SecondStarts(SecondStart.SKIP, SecondStart.WAIT,
			SecondStart.WAIT);

	private static final int DEFAULT_KEEP_SUCCESSFUL = 2;

	private static final int DEFAULT_KEEP_FAILED = 3;

	private final SettingReader settings;

	private final ZoneId hostTimeZone;

	/**
	 * @param settings     the values of the admin settings
	 * @param hostTimeZone the time zone of the host of core: a time zone with a zone name, or only an offset
	 */
	AppliedSettingsService(SettingReader settings, ZoneId hostTimeZone) {
		this.settings = settings;
		this.hostTimeZone = hostTimeZone;
	}

	/**
	 * Reads the admin settings from the database at each call, so a change is visible at the next call. An operation calls
	 * this method 1 time and uses the result for each of its steps.
	 *
	 * @return the time zone of the current tenant and the admin limits of the installation
	 * @throws IllegalStateException when the database value of an admin setting has not the type of the setting
	 */
	public AdminSettings adminSettings() {
		return new AdminSettings(settings.text(WorkflowSettingsConfig.TIME_ZONE).orElse(null),
				settings.integer(WorkflowSettingsConfig.MAX_DURATION_HOURS),
				settings.truthValue(WorkflowSettingsConfig.FULL_LOG_PERMITTED),
				settings.integer(WorkflowSettingsConfig.MAX_FULL_LOGS));
	}

	/**
	 * Calculates the applied settings. It does not examine the choices: a stored zone name can be unknown after a change
	 * to another Java, and a read of the workflow must still give it.
	 *
	 * @param choices the choices of the workflow; a stored one can be above an admin limit that is lower now
	 * @param admin   the values of {@link #adminSettings()}
	 * @return for each setting the choice, the admin limit when the choice or the default is above it, or the default
	 */
	public AppliedSettings applied(WorkflowSettings choices, AdminSettings admin) {
		return new AppliedSettings(timeZone(choices.timeZone(), admin.timeZone()),
				maxDurationSeconds(choices.maxDurationSeconds(), admin.maxDurationSeconds()),
				secondStarts(choices.secondStart()), fullLog(choices.fullLog(), admin));
	}

	/**
	 * @param choice   the zone name of the workflow, or {@code null}
	 * @param ofTenant the zone name of the tenant, or {@code null}
	 */
	private String timeZone(String choice, String ofTenant) {
		if (choice != null) {
			return choice;
		}
		return ofTenant != null ? ofTenant : hostTimeZone.getId();
	}

	/** The admin limit is also the default. */
	private static long maxDurationSeconds(Long choice, long limit) {
		return choice == null ? limit : Math.min(choice, limit);
	}

	private static SecondStarts secondStarts(SecondStart choice) {
		return choice == null ? DEFAULT_SECOND_STARTS : new SecondStarts(choice, choice, choice);
	}

	/** A full log that is not permitted keeps its numbers: they apply again when an installation admin permits it. */
	private static AppliedSettings.FullLog fullLog(WorkflowSettings.FullLog choices, AdminSettings admin) {
		return new AppliedSettings.FullLog(admin.fullLogPermitted() && Boolean.TRUE.equals(choices.enabled()),
				numberOfLogs(choices.keepSuccessful(), DEFAULT_KEEP_SUCCESSFUL, admin.maxFullLogs()),
				numberOfLogs(choices.keepFailed(), DEFAULT_KEEP_FAILED, admin.maxFullLogs()));
	}

	private static int numberOfLogs(Integer choice, int defaultNumber, int limit) {
		return Math.min(choice == null ? defaultNumber : choice, limit);
	}

}
