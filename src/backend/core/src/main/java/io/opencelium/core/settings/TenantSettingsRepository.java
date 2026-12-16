package io.opencelium.core.settings;

import io.opencelium.core.tenant.TenantDocuments;

/**
 * The database values of the tenant settings of the current tenant: 1 tenant document of the collection
 * {@code tenant_settings} for each tenant, with a value for each tenant setting that is different from its default.
 * Only the settings service reads and writes it.
 */
final class TenantSettingsRepository {

	private final TenantDocuments documents;

	/** @param documents the tenant-document access, the only path to the documents of the current tenant */
	TenantSettingsRepository(TenantDocuments documents) {
		this.documents = documents;
	}

}
