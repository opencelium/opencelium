/**
 * The tenants: the current tenant of a request or of a task, and the access to the tenant documents.
 * <p>
 * <b>Parts:</b> {@code json}: the stored form of a JSON value in a tenant document. It is open to other features as
 * {@code tenant::json}, and it uses no type of this package.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "config", "config::mongo" })
package io.opencelium.core.tenant;

import org.springframework.modulith.ApplicationModule;
