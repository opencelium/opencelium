package io.opencelium.core.authz;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.security.access.prepost.PreAuthorize;

/**
 * The endpoint needs the permission rule {@link StoredTenantAdmin}. On a controller class, the annotation applies to
 * each endpoint method.
 */
@Target({ ElementType.METHOD, ElementType.TYPE })
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("@" + AuthzConfig.STORED_TENANT_ADMIN + ".check(authentication)")
public @interface StoredTenantAdminOnly {

}
