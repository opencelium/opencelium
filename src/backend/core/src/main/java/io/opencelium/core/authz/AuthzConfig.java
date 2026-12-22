package io.opencelium.core.authz;

import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;

import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.OpenCeliumProperties;

/**
 * The access control of core: the method security of Spring Security, and the permission rules that an endpoint
 * names with an annotation. The authentication gives each role of the user as an authority; the rules here read the
 * authorities, so no security filter and no feature examines a role.
 */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
class AuthzConfig {

	/** The name of the bean of {@link InstallationAdmin}; the expression of {@link InstallationAdminOnly} uses it. */
	static final String INSTALLATION_ADMIN = "installationAdmin";

	/** The name of the bean of {@link TenantAdmin}; the expression of {@link TenantAdminOnly} uses it. */
	static final String TENANT_ADMIN = "tenantAdmin";

	/** The name of the bean of {@link StoredTenantAdmin}; the expression of {@link StoredTenantAdminOnly} uses it. */
	static final String STORED_TENANT_ADMIN = "storedTenantAdmin";

	/** The name of the bean of {@link Member}; the expression of {@link MemberOnly} uses it. */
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

	/** The permission rule of each endpoint in the OpenAPI document, only when the API documentation is on. */
	@Bean
	@ConditionalOnBooleanProperty(ApiDocs.ENABLED)
	OperationCustomizer apiDocsPermissions() {
		return new ApiDocsPermissions();
	}

}
