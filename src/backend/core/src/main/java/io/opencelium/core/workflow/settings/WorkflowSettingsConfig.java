package io.opencelium.core.workflow.settings;

import java.time.ZoneId;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingOwner;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.settings.SettingType;
import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.shared.ZoneName;

@Configuration(proxyBeanMethods = false)
class WorkflowSettingsConfig {

	static final String TIME_ZONE = "workflows.time-zone";

	private static final int TIME_ZONE_MAX_LENGTH = 255;

	/**
	 * Without a default: core does not store a value that is equal to the default. With the time zone of the host as
	 * the default, a tenant that chose this zone name would get another time zone after a change of the host.
	 */
	@Bean
	SettingDefinition workflowTimeZoneSetting() {
		return new SettingDefinition(TIME_ZONE, SettingType.TEXT, null, 1, TIME_ZONE_MAX_LENGTH, null,
				value -> value instanceof String text && ZoneName.isZoneName(text), SettingOwner.TENANT);
	}

	/** The owner of the 3 admin limits must stay the installation: in the cloud mode, they protect other tenants. */
	@Bean
	SettingDefinition runMaxDurationSetting() {
		return new SettingDefinition(AdminSettings.MAX_DURATION_HOURS, SettingType.INTEGER, 24, 1, Integer.MAX_VALUE);
	}

	@Bean
	SettingDefinition runFullLogPermittedSetting() {
		return new SettingDefinition(AdminSettings.FULL_LOG_PERMITTED, SettingType.BOOLEAN, true, 0, 0);
	}

	@Bean
	SettingDefinition runMaxFullLogsSetting() {
		return new SettingDefinition(AdminSettings.MAX_FULL_LOGS, SettingType.INTEGER, 10, 1, Integer.MAX_VALUE);
	}

	@Bean
	AppliedSettingsService appliedSettingsService(SettingReader settings) {
		return new AppliedSettingsService(settings, ZoneId.systemDefault());
	}

}
