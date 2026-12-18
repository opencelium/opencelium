package io.opencelium.core.authz;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.security.access.prepost.PreAuthorize;

/**
 * An endpoint method with this annotation, or each endpoint method of a controller class with it, needs the
 * permission rule {@link StoredTenantAdmin}: the rule "tenant admin" with the sender as the database of the current
 * tenant holds it now. The method security of Spring Security examines the rule before the method runs; a request that
 * does not pass gets the status code 403, and a request whose sender the database does not hold any more gets the
 * answer to a request without a valid token. A feature names the rule with this annotation and does not read a role
 * itself.
 */
@Target({ ElementType.METHOD, ElementType.TYPE })
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("@" + AuthzConfig.STORED_TENANT_ADMIN + ".check(authentication)")
public @interface StoredTenantAdminOnly {

}
