/**
 * Authorization: the roles, the permission rules of the endpoints, and the access control of a resource with an ACL.
 * This feature reads the stored sender through {@link io.opencelium.core.authz.StoredSenders}, which it declares and
 * the users feature implements, so that it depends on no feature with users or resources.
 */
@ApplicationModule(allowedDependencies = "config")
package io.opencelium.core.authz;

import org.springframework.modulith.ApplicationModule;
