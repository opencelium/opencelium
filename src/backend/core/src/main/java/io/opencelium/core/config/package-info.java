/**
 * The bootstrap configuration: the properties of the yml file and of the env file, the data directory, the clock, and
 * the MongoDB connection.
 * <p>
 * Each other feature builds on this one, so it can use no other feature: the list of the annotation is empty, and the
 * build fails on a use of any other feature.
 */
@ApplicationModule(allowedDependencies = {})
package io.opencelium.core.config;

import org.springframework.modulith.ApplicationModule;
