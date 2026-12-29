package io.opencelium.core.settings;

import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.MongoTemplate;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantDocuments;

@Configuration(proxyBeanMethods = false)
class SettingsConfig {

	@Bean
	SettingRegistry settingRegistry(List<SettingDefinition> definitions) {
		return new SettingRegistry(definitions);
	}

	@Bean
	SettingsRepository settingsRepository(MongoTemplate mongo) {
		return new SettingsRepository(mongo);
	}

	@Bean
	TenantSettingsRepository tenantSettingsRepository(TenantDocuments documents) {
		return new TenantSettingsRepository(documents);
	}

	@Bean
	SettingsService settingsService(SettingRegistry registry, SettingsRepository repository,
			TenantSettingsRepository tenantRepository, SecretProvider secrets, CurrentTenant currentTenant) {
		return new SettingsService(registry, repository, tenantRepository, secrets, currentTenant);
	}

}
