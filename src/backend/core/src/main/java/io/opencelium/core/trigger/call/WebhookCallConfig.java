package io.opencelium.core.trigger.call;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.auth.OpenPath;
import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingType;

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

	/// The owner must stay the installation: a tenant admin could raise a limit that protects the memory of core.
	@Bean
	SettingDefinition webhookMaxBodySizeSetting() {
		return new SettingDefinition(StartDataReader.MAX_BODY_SIZE_MB, SettingType.INTEGER, 1, 1, 10);
	}

}
