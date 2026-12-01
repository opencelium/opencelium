package io.opencelium.core.secrets;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.MongoTemplate;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.secrets.keys.DekAccess;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantDocuments;

/**
 * The secret storage of core, as the secret provider of the application: 1 provider for the secrets of the
 * installation and for the secrets of the tenants. The TOTP secrets make their secrets through that provider, and the
 * comparison of a TOTP code reads them through it.
 */
@Configuration(proxyBeanMethods = false)
class SecretsConfig {

	/** @param mongo the template of the database that the yml file names, for the secrets of the installation */
	@Bean
	SecretProvider secretProvider(MongoTemplate mongo, TenantDocuments documents, CurrentTenant currentTenant,
			DekAccess dekAccess, Clock clock) {
		SecretCipher cipher = new SecretCipher();
		var tenantSecrets = new TenantSecretStorage(currentTenant, documents, dekAccess, cipher, clock);
		return new MongoSecretStorage(mongo, tenantSecrets, dekAccess, cipher, clock);
	}

	@Bean
	TotpSecrets totpSecrets(SecretProvider secretProvider) {
		return new TotpSecrets(secretProvider);
	}

	@Bean
	TotpCodes totpCodes(SecretProvider secretProvider) {
		return new TotpCodes(secretProvider);
	}

}
