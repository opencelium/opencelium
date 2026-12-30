package io.opencelium.core.trigger.call;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.auth.OpenPath;

@Configuration(proxyBeanMethods = false)
class WebhookCallConfig {

	@Bean
	OpenPath webhookCallPath() {
		return new OpenPath(WebhookCallController.CALL_PATH);
	}

	@Bean
	OpenPath webhookLinkPath() {
		return new OpenPath(WebhookCallController.LINK_PATH);
	}

}
