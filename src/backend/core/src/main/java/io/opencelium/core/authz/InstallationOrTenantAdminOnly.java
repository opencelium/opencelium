package io.opencelium.core.authz;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.security.access.prepost.PreAuthorize;

/**
 * The method security does not see the body: an endpoint whose data has an owner for each rule must examine the rule of
 * that owner itself.
 */
@Target({ ElementType.METHOD, ElementType.TYPE })
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("@" + AuthzConfig.INSTALLATION_ADMIN + ".check(authentication) or @" + AuthzConfig.STORED_TENANT_ADMIN
		+ ".check(authentication)")
public @interface InstallationOrTenantAdminOnly {

}
