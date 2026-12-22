package io.opencelium.core.authz;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.security.access.prepost.PreAuthorize;

/**
 * An endpoint method with this annotation, or each endpoint method of a controller class with it, needs 1 of the
 * 2 permission rules {@link InstallationAdmin} and {@link StoredTenantAdmin}. The method security of Spring Security
 * examines the rules before the method runs; a request that passes none gets the status code 403. The method security
 * does not see the body of a request, so an endpoint whose data has an owner for each rule examines the rule of that
 * owner itself, with {@link InstallationAdmin#check} and {@link StoredTenantAdmin#check}. The 2 rules read the stored
 * sender, so a sender that the database does not hold any more gets the answer to a request without a valid token. A
 * feature names the rules with this annotation and does not read a role itself.
 */
@Target({ ElementType.METHOD, ElementType.TYPE })
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("@" + AuthzConfig.INSTALLATION_ADMIN + ".check(authentication) or @" + AuthzConfig.STORED_TENANT_ADMIN
		+ ".check(authentication)")
public @interface InstallationOrTenantAdminOnly {

}
