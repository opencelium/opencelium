/**
 * The invokers: the check of an invoker file, the upload of invoker files and the read of an invoker.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "config", "settings", "tenant" })
package io.opencelium.core.invoker;

import org.springframework.modulith.ApplicationModule;
