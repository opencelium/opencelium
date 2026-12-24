/**
 * The start of the runs of the workflows. The feature has 1 part so far: the installation settings with the limits of
 * the execution data, the values that the nodes of a run read from the results of earlier nodes, and with the limits of
 * the calculation of an expression.
 * <p>
 * No other feature uses a type of this package: the settings feature collects the setting definitions as beans, and an
 * installation admin reads and changes their values through the settings API.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = "settings")
package io.opencelium.core.dispatch;

import org.springframework.modulith.ApplicationModule;
