package io.opencelium.core.settings;

import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.MongoTemplate;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantDocuments;

/**
 * The runtime settings: the registry of the setting definitions that the features declare as beans, the repositories
 * of their database values for the 2 owners, and the service that reads and changes them.
 */
@Configuration(proxyBeanMethods = false)
class SettingsConfig {

	@Bean
	SettingRegistry settingRegistry(List<SettingDefinition> definitions) {
		return new SettingRegistry(definitions);
	}

	/** @param mongo the template of the database that the yml file names */
	@Bean
	SettingsRepository settingsRepository(MongoTemplate mongo) {
		return new SettingsRepository(mongo);
	}

	/** @param documents the tenant-document access, which limits each operation to the current tenant */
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
