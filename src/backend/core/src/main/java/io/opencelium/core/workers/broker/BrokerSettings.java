package io.opencelium.core.workers.broker;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingType;
import io.opencelium.execution.transport.amqp.AmqpConnectionValues;

/**
 * {@code core.dispatch} reads {@code broker.host} by its key: each run fails at its start while the setting has a
 * value, because core cannot send a run to a broker yet.
 */
@Configuration(proxyBeanMethods = false)
class BrokerSettings {

	static final SettingDefinition HOST = new SettingDefinition("broker.host", SettingType.HOST, null, 1, 253);

	static final SettingDefinition PORT = new SettingDefinition("broker.port", SettingType.INTEGER, null, 1, 65535);

	static final SettingDefinition VIRTUAL_HOST = new SettingDefinition("broker.virtual-host", SettingType.TEXT,
			AmqpConnectionValues.DEFAULT_VIRTUAL_HOST, 1, 255);

	static final SettingDefinition USERNAME = new SettingDefinition("broker.username", SettingType.TEXT, null, 1, 255);

	static final SettingDefinition TLS = new SettingDefinition("broker.tls", SettingType.BOOLEAN,
			AmqpConnectionValues.DEFAULT_TLS, 0, 0);

	static final SettingDefinition CA_CERTIFICATE = new SettingDefinition("broker.ca-certificate",
			SettingType.CERTIFICATE, null, 1, 64 * 1024);

	static final SettingDefinition PASSWORD = new SettingDefinition("broker.password", SettingType.SECRET, null, 1, 255)
			.withAddress(HOST.key(), PORT.key(), TLS.key(), CA_CERTIFICATE.key());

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
	SettingDefinition brokerTlsSetting() {
		return TLS;
	}

	@Bean
	SettingDefinition brokerCaCertificateSetting() {
		return CA_CERTIFICATE;
	}

	@Bean
	SettingDefinition brokerPasswordSetting() {
		return PASSWORD;
	}

}
