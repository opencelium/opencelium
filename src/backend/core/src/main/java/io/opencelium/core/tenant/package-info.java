/**
 * The tenants: the current tenant of a request or of a task, and the access to the tenant documents.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "config", "config::mongo" })
package io.opencelium.core.tenant;

import org.springframework.modulith.ApplicationModule;
