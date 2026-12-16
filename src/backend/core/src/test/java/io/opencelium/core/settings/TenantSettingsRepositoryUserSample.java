package io.opencelium.core.settings;

/**
 * Breaks the rule "the settings collections only through the settings service": another class of the package holds
 * the repository of the tenant settings. A test of the build rules imports it; it is no bean.
 */
class TenantSettingsRepositoryUserSample {

	TenantSettingsRepository use(TenantSettingsRepository repository) {
		return repository;
	}

}
