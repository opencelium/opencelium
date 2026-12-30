package io.opencelium.core.trigger.schedule;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingOwner;
import io.opencelium.core.settings.SettingType;

@Configuration(proxyBeanMethods = false)
class ScheduleConfig {

	static final String SCHEDULES_PAUSED = "workflows.schedules-paused";

	@Bean
	SettingDefinition schedulesPausedSetting() {
		return new SettingDefinition(SCHEDULES_PAUSED, SettingType.BOOLEAN, false, 0, 0, null, null,
				SettingOwner.TENANT);
	}

}
