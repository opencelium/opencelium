package io.opencelium.core.workers.broker;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingType;

/**
 * {@code core.dispatch} reads {@code broker.host} by its key: each run fails at its start while the setting has a
 * value, because core cannot send a run to a broker yet.
 */
@Configuration(proxyBeanMethods = false)
class BrokerSettings {

	static final SettingDefinition HOST = new SettingDefinition("broker.host", SettingType.HOST, null, 1, 253);

	static final SettingDefinition PORT = new SettingDefinition("broker.port", SettingType.INTEGER, 5672, 1, 65535);

	static final SettingDefinition VIRTUAL_HOST = new SettingDefinition("broker.virtual-host", SettingType.TEXT, "/", 1,
			255);

	static final SettingDefinition USERNAME = new SettingDefinition("broker.username", SettingType.TEXT, null, 1, 255);

	static final SettingDefinition PASSWORD = new SettingDefinition("broker.password", SettingType.SECRET, null, 1, 255)
			.withAddress(HOST.key(), PORT.key());

	@Bean
	SettingDefinition brokerHostSetting() {
		return HOST;
	}

	@Bean
	SettingDefinition brokerPortSetting() {
		return PORT;
	}

	@Bean
	SettingDefinition brokerVirtualHostSetting() {
		return VIRTUAL_HOST;
	}

	@Bean
	SettingDefinition brokerUsernameSetting() {
		return USERNAME;
	}

	@Bean
	SettingDefinition brokerPasswordSetting() {
		return PASSWORD;
	}

}
