package io.opencelium.core.authz;

import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;

import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.OpenCeliumProperties;

/**
 * The authentication gives each role of the user as an authority. The permission rules here read the authorities, so no
 * security filter and no feature examines a role.
 */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
class AuthzConfig {

	static final String INSTALLATION_ADMIN = "installationAdmin";

	static final String TENANT_ADMIN = "tenantAdmin";

	static final String STORED_TENANT_ADMIN = "storedTenantAdmin";

	static final String MEMBER = "member";

	@Bean(INSTALLATION_ADMIN)
	InstallationAdmin installationAdmin(OpenCeliumProperties properties, StoredSenders senders) {
		return new InstallationAdmin(properties.deploymentMode(), senders);
	}

	@Bean(TENANT_ADMIN)
	TenantAdmin tenantAdmin(OpenCeliumProperties properties) {
		return new TenantAdmin(properties.deploymentMode());
	}

	@Bean(STORED_TENANT_ADMIN)
	StoredTenantAdmin storedTenantAdmin(OpenCeliumProperties properties, StoredSenders senders) {
		return new StoredTenantAdmin(properties.deploymentMode(), senders);
	}

	@Bean(MEMBER)
	Member member(OpenCeliumProperties properties, StoredSenders senders) {
		return new Member(properties.deploymentMode(), senders);
	}

	@Bean
	@ConditionalOnBooleanProperty(ApiDocs.ENABLED)
	OperationCustomizer apiDocsPermissions() {
		return new ApiDocsPermissions();
	}

}
