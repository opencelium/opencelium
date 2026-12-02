/**
 * Authorization: the roles and the permission rules of the endpoints.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = "config")
package io.opencelium.core.authz;

import org.springframework.modulith.ApplicationModule;
