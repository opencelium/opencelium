/**
 * The runtime settings: their definitions, the registry that collects them, and the service that reads and writes
 * them.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other. A feature
 * that declares a setting uses this one, never the reverse.
 */
@ApplicationModule(allowedDependencies = { "authz", "config", "tenant" })
package io.opencelium.core.settings;

import org.springframework.modulith.ApplicationModule;
