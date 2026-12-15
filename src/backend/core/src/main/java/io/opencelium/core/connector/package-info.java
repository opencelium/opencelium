/**
 * The connectors: the make of a connector from an invoker, with the values of the items of the invoker.
 * <p>
 * <b>API for other features:</b> none. Each type is in a sub-package, which other features cannot use.
 * <p>
 * <b>Parts</b>:
 * <ul>
 * <li>{@code store}: the make, the stored connectors and the endpoints.</li>
 * <li>{@code values}, {@code ConnectorValues}: the value rules of a make, from the items of the invoker.</li>
 * </ul>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "tenant", "user::username-lookup",
		"invoker::connectors" })
package io.opencelium.core.connector;

import org.springframework.modulith.ApplicationModule;
