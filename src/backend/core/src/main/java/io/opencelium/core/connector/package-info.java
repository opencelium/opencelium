/**
 * The connectors: the make of a connector from an invoker, with the values of the items of the invoker, the read of 1
 * connector with its masked values, and the list of the connectors that an OpenCelium user owns or that are shared
 * with it.
 * <p>
 * <b>API for other features:</b> none. Each type is in a sub-package, which other features cannot use.
 * <p>
 * <b>Parts</b>:
 * <ul>
 * <li>{@code store}: the make, the read, the list, the stored connectors and the endpoints.</li>
 * <li>{@code values}, {@code ConnectorValues}: the value rules of a make, and the values and the missing items of a
 * read, from the items of the invoker.</li>
 * </ul>
 * <b>Shared by the parts:</b> {@code shared} holds the error responses, the field errors of a body with their problem
 * codes, the read form of a connector, and the limit and the refusal of a request body. It uses the value errors of
 * {@code values} and no other part.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "tenant", "user::username-lookup",
		"invoker::connectors" })
package io.opencelium.core.connector;

import org.springframework.modulith.ApplicationModule;
