package io.opencelium.core.workflow.settings;

import java.time.ZoneId;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.shared.AppliedSettings;
import io.opencelium.core.workflow.shared.SecondStart;
import io.opencelium.core.workflow.shared.WorkflowSettings;

public class AppliedSettingsService {

	private static final SecondStart DEFAULT_SECOND_START = SecondStart.PARALLEL;

	private static final int DEFAULT_KEEP_SUCCESSFUL = 2;

	private static final int DEFAULT_KEEP_FAILED = 3;

	private final SettingReader settings;

	private final ZoneId hostTimeZone;

	AppliedSettingsService(SettingReader settings, ZoneId hostTimeZone) {
		this.settings = settings;
		this.hostTimeZone = hostTimeZone;
	}

	/**
	 * An operation must call this only 1 time: an admin can change a setting between 2 calls, and the check and the
	 * applied settings of 1 response must agree.
	 */
	public AdminSettings adminSettings() {
		return new AdminSettings(timeZoneOfTenant(),
				settings.integer(AdminSettings.MAX_DURATION_HOURS),
				settings.truthValue(AdminSettings.FULL_LOG_PERMITTED),
				settings.integer(AdminSettings.MAX_FULL_LOGS));
	}

	public AppliedSettings applied(WorkflowSettings choices, AdminSettings admin) {
		return new AppliedSettings(timeZone(choices.timeZone(), admin.timeZone()),
				maxDurationSeconds(choices.maxDurationSeconds(), admin.maxDurationSeconds()),
				secondStart(choices.secondStart()), fullLog(choices.fullLog(), admin));
	}

	/** For many workflows, call this only 1 time: each call reads the setting of the tenant from the database. */
	public Function<@Nullable String, String> timeZones() {
		String ofTenant = timeZoneOfTenant();
		return choice -> timeZone(choice, ofTenant);
	}

	private @Nullable String timeZoneOfTenant() {
		return settings.text(WorkflowSettingsConfig.TIME_ZONE).orElse(null);
	}

	private String timeZone(@Nullable String choice, @Nullable String ofTenant) {
		if (choice != null) {
			return choice;
		}
		return ofTenant != null ? ofTenant : hostTimeZone.getId();
	}

	private static long maxDurationSeconds(Long choice, long limit) {
		return choice == null ? limit : Math.min(choice, limit);
	}

	public SecondStart secondStart(SecondStart choice) {
		return choice == null ? DEFAULT_SECOND_START : choice;
	}

	private static AppliedSettings.FullLog fullLog(WorkflowSettings.FullLog choices, AdminSettings admin) {
		return new AppliedSettings.FullLog(admin.fullLogPermitted() && Boolean.TRUE.equals(choices.enabled()),
				numberOfLogs(choices.keepSuccessful(), DEFAULT_KEEP_SUCCESSFUL, admin.maxFullLogs()),
				numberOfLogs(choices.keepFailed(), DEFAULT_KEEP_FAILED, admin.maxFullLogs()));
	}

	private static int numberOfLogs(Integer choice, int defaultNumber, int limit) {
		return Math.min(choice == null ? defaultNumber : choice, limit);
	}

}
