package io.opencelium.core.workers.broker;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.secrets.keys.CorePublicKey;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.execution.transport.amqp.AmqpConnectionTimer;

@Configuration(proxyBeanMethods = false)
class BrokerConfig {

	@Bean
	BrokerConnectionService brokerConnectionService(SettingReader settings, SecretProvider secrets,
			CorePublicKey corePublicKey, ObjectProvider<HeartbeatListener> heartbeats) {
		// Looked up at each heartbeat: the listener answers through this service, so the service must exist first.
		return new BrokerConnectionService(settings, secrets, corePublicKey,
				message -> heartbeats.getObject().read(message));
	}

	@Bean
	AmqpConnectionTimer brokerConnectionTimer(BrokerConnectionService broker) {
		return new AmqpConnectionTimer(broker::check, broker::close, broker::state, AmqpConnectionTimer::newThread);
	}

}
