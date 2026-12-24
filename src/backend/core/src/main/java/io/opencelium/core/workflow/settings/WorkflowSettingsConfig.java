package io.opencelium.core.workflow.settings;

import java.time.ZoneId;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingOwner;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.settings.SettingType;
import io.opencelium.core.workflow.shared.ZoneName;

/**
 * The 4 admin settings of the workflows, and the service that uses their values. The time zone belongs to the tenant,
 * because each tenant has its own schedules. The 3 admin limits belong to the installation, because a long run holds a
 * place of the engine and a full log uses the database. The definitions are the only place of the defaults and of the
 * limits of a value.
 */
@Configuration(proxyBeanMethods = false)
class WorkflowSettingsConfig {

	/** The setting key of the time zone of the tenant. */
	static final String TIME_ZONE = "workflows.time-zone";

	/** The setting key of the longest run time of each workflow in hours. */
	static final String MAX_DURATION_HOURS = "runs.max-duration-hours";

	/** The setting key of the permission for a full log. */
	static final String FULL_LOG_PERMITTED = "runs.full-log-permitted";

	/** The setting key of the largest number of full logs of 1 workflow, for each result of a run. */
	static final String MAX_FULL_LOGS = "runs.max-full-logs";

	/** Longer than each zone name. The rule of the setting refuses each other text. */
	private static final int TIME_ZONE_MAX_LENGTH = 255;

	/**
	 * The setting has no default, because core does not keep a value that is the default. With the time zone of the host as
	 * the default, a tenant admin could set that zone name, and the tenant would still get another time zone after a change
	 * of the host.
	 */
	@Bean
	SettingDefinition workflowTimeZoneSetting() {
		return new SettingDefinition(TIME_ZONE, SettingType.TEXT, null, 1, TIME_ZONE_MAX_LENGTH, null,
				value -> value instanceof String text && ZoneName.isZoneName(text), SettingOwner.TENANT);
	}

	/** An installation admin can set each limit as high as the number type of a setting permits. */
	@Bean
	SettingDefinition runMaxDurationSetting() {
		return new SettingDefinition(MAX_DURATION_HOURS, SettingType.INTEGER, 24, 1, Integer.MAX_VALUE);
	}

	@Bean
	SettingDefinition runFullLogPermittedSetting() {
		return new SettingDefinition(FULL_LOG_PERMITTED, SettingType.BOOLEAN, true, 0, 0);
	}

	@Bean
	SettingDefinition runMaxFullLogsSetting() {
		return new SettingDefinition(MAX_FULL_LOGS, SettingType.INTEGER, 10, 1, Integer.MAX_VALUE);
	}

	/** Reads the time zone of the host at the start of core. */
	@Bean
	AppliedSettingsService appliedSettingsService(SettingReader settings) {
		return new AppliedSettingsService(settings, ZoneId.systemDefault());
	}

}
