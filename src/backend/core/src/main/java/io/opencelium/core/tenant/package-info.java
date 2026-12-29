/** The current tenant of a request or of a task, and the access to the tenant documents. */
@ApplicationModule(allowedDependencies = { "config", "config::mongo" })
package io.opencelium.core.tenant;

import org.springframework.modulith.ApplicationModule;
