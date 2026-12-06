/**
 * The invokers: the check of an invoker file.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "config", "settings" })
package io.opencelium.core.invoker;

import org.springframework.modulith.ApplicationModule;
