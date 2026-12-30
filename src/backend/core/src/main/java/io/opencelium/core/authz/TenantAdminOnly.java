package io.opencelium.core.authz;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.security.access.prepost.PreAuthorize;

/**
 * Reads only the roles of the session JWT, so an admin that lost the role {@code ADMIN} passes until the JWT expires: a
 * change that stays needs {@link StoredTenantAdminOnly}.
 */
@Target({ ElementType.METHOD, ElementType.TYPE })
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("@" + AuthzConfig.TENANT_ADMIN + ".check(authentication)")
public @interface TenantAdminOnly {

}
