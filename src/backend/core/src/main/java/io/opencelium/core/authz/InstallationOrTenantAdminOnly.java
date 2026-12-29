package io.opencelium.core.authz;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.security.access.prepost.PreAuthorize;

/**
 * The endpoint needs 1 of the 2 permission rules {@link InstallationAdmin} and {@link StoredTenantAdmin}. On a
 * controller class, the annotation applies to each endpoint method.
 * <p>
 * The method security does not see the body of a request, so an endpoint whose data has an owner for each rule examines
 * the rule of that owner itself, with {@link InstallationAdmin#check} and {@link StoredTenantAdmin#check}.
 */
@Target({ ElementType.METHOD, ElementType.TYPE })
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("@" + AuthzConfig.INSTALLATION_ADMIN + ".check(authentication) or @" + AuthzConfig.STORED_TENANT_ADMIN
		+ ".check(authentication)")
public @interface InstallationOrTenantAdminOnly {

}
