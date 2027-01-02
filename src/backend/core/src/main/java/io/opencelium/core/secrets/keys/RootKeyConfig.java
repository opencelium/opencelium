package io.opencelium.core.secrets.keys;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.data.mongodb.core.MongoTemplate;

import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.execution.host.DataDirectory;
import io.opencelium.execution.secrets.EngineKeys;

@Configuration(proxyBeanMethods = false)
public final class RootKeyConfig {

	@Bean
	RootKeyResolver rootKeyResolver(OpenCeliumProperties properties, DataDirectory dataDirectory,
			ConfigurableEnvironment environment) {
		// The operating system's variables only: the master key is never read from application.yml.
		var variables = environment.getSystemEnvironment();
		return new RootKeyResolver(properties.deploymentMode(), name -> (String) variables.get(name),
				properties.masterKeyFile(), dataDirectory.path(), new RootKeyGenerator());
	}

	@Bean
	RootKey rootKey(RootKeyResolver resolver, WrappedDekRepository repository) {
		return resolver.resolve(repository::existsAny);
	}

	@Bean
	DekWrapper dekWrapper() {
		return new DekWrapper();
	}

	@Bean
	TenantDeks tenantDeks(CurrentTenant currentTenant, TenantDocuments documents, DekWrapper wrapper, RootKey rootKey,
			Clock clock) {
		return new TenantDeks(currentTenant, documents, wrapper, rootKey, clock);
	}

	@Bean
	DekAccess dekAccess(MongoTemplate mongo, TenantDeks tenantDeks, DekWrapper wrapper, RootKey rootKey) {
		return new DekAccess(mongo, tenantDeks, wrapper, rootKey);
	}

	@Bean
	KeyStartupCanary keyStartupCanary(WrappedDekRepository repository, DekWrapper wrapper, RootKey rootKey) {
		return new KeyStartupCanary(repository, wrapper, rootKey);
	}

	@Bean
	SigningKeyLoader signingKeyLoader(MongoTemplate mongo, DekWrapper wrapper, RootKey rootKey,
			KeyStartupCanary canary, DekAccess dekAccess, Clock clock) {
		return new SigningKeyLoader(mongo, wrapper, new SigningKeyCipher(), rootKey, canary, dekAccess, clock);
	}

	@Bean
	JobMessageKeysLoader jobMessageKeysLoader(MongoTemplate mongo, SigningKeyLoader signingKeyLoader,
			DekAccess dekAccess, Clock clock) {
		return new JobMessageKeysLoader(mongo, new JobMessageKeyCipher(), signingKeyLoader, dekAccess, clock);
	}

	@Bean
	EngineKeys engineKeys(JobMessageKeysLoader loader) {
		return new LoadedEngineKeys(loader);
	}

	@Bean
	SealKeys sealKeys(JobMessageKeysLoader loader) {
		return new SealKeys(loader);
	}

	@Bean
	CorePublicKey corePublicKey(JobMessageKeysLoader loader) {
		return new CorePublicKey(loader);
	}

	@Bean
	TokenSignature tokenSignature(SigningKeyLoader loader, Clock clock) {
		return new TokenSignature(loader::signingKey, clock);
	}

}
