package io.opencelium.core.workers.broker;

import java.util.concurrent.ScheduledThreadPoolExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.settings.SettingReader;

@Configuration(proxyBeanMethods = false)
class BrokerConfig {

	@Bean
	BrokerConnectionService brokerConnectionService(SettingReader settings, SecretProvider secrets) {
		return new BrokerConnectionService(settings, secrets);
	}

	@Bean
	BrokerConnectionTimer brokerConnectionTimer(BrokerConnectionService broker) {
		return new BrokerConnectionTimer(broker,
				() -> new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().name("broker-connection").daemon().factory()));
	}

}
